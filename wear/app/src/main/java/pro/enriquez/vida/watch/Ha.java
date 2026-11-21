package pro.enriquez.vida.watch;

import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;

/** Cliente mínimo de Home Assistant: WebSocket (estados, servicios, datos de Vida) + REST (calendarios). */
final class Ha {
    interface Cb { void on(JSONObject msg); }
    interface Listener { void onStatus(String status); void onStates(); void onUser(String key, JSONObject value); }

    static final String[] BASES = {
        "http://192.168.1.20", "http://100.82.42.25", "http://192.168.1.20:8123", "http://100.82.42.25:8123"
    };

    final Map<String, JSONObject> states = new ConcurrentHashMap<>();
    volatile boolean ready;
    volatile String base = BASES[0];
    String status = "Conectando…";

    private final OkHttpClient http = new OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS)
        .pingInterval(25, TimeUnit.SECONDS).build();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<Integer, Cb> pend = new HashMap<>();
    private final Listener lis;
    private WebSocket ws;
    private int idc = 1, baseIdx = 0, gen = 0;
    private boolean want;

    private final android.content.Context ctx;
    Ha(android.content.Context c, Listener l) { ctx = c; lis = l; }

    /** Token guardado en el reloj (enviado por intent) o, si no hay, el incluido al compilar. */
    String token() {
        String t = Store.getStr(ctx, "token", "");
        return t.length() > 20 ? t : Config.TOKEN;
    }

    boolean hasToken() { String t = token(); return t != null && t.length() > 20; }

    void start() {
        if (want) return;
        want = true;
        if (!hasToken()) { setStatus("Falta el token de Home Assistant"); return; }
        connect();
    }

    void stop() {
        want = false;
        gen++;
        ready = false;
        if (ws != null) { ws.close(1000, null); ws = null; }
    }

    void reconnect() { stop(); baseIdx = 0; start(); }

    private void setStatus(String s) { status = s; main.post(() -> lis.onStatus(s)); }

    private void connect() {
        if (!want) return;
        final int g = ++gen;
        final String b = BASES[baseIdx % BASES.length];
        Request rq = new Request.Builder().url(b.replace("http", "ws") + "/api/websocket").build();
        setStatus("Conectando…");
        ws = http.newWebSocket(rq, new WebSocketListener() {
            @Override public void onMessage(WebSocket w, String t) {
                if (g != gen) return;
                try { handle(new JSONObject(t), b); } catch (Exception ignored) { }
            }
            @Override public void onFailure(WebSocket w, Throwable e, Response r) { lost(g); }
            @Override public void onClosed(WebSocket w, int c, String r) { lost(g); }
        });
    }

    private void lost(int g) {
        if (g != gen) return;
        ready = false;
        if (!want) return;
        baseIdx++;
        setStatus("Sin conexión · reintentando");
        main.postDelayed(this::connect, 2500);
    }

    private void handle(JSONObject m, String b) throws Exception {
        String t = m.optString("type");
        switch (t) {
            case "auth_required":
                ws.send(new JSONObject().put("type", "auth").put("access_token", token()).toString());
                break;
            case "auth_invalid":
                want = false;
                setStatus("Token inválido");
                break;
            case "auth_ok":
                base = b;
                ready = true;
                setStatus("Conectado");
                send(new JSONObject().put("type", "get_states"), r -> {
                    JSONArray a = r.optJSONArray("result");
                    if (a == null) return;
                    for (int i = 0; i < a.length(); i++) {
                        JSONObject e = a.optJSONObject(i);
                        if (e != null) states.put(e.optString("entity_id"), e);
                    }
                    main.post(lis::onStates);
                });
                send(new JSONObject().put("type", "subscribe_events").put("event_type", "state_changed"), null);
                for (String k : new String[]{"vida_data", "vida_cupones"}) {
                    final String key = k;
                    send(new JSONObject().put("type", "frontend/get_user_data").put("key", key), r -> {
                        JSONObject res = r.optJSONObject("result");
                        JSONObject v = res == null ? null : res.optJSONObject("value");
                        main.post(() -> lis.onUser(key, v));
                    });
                }
                break;
            case "result": {
                Cb cb;
                synchronized (pend) { cb = pend.remove(m.optInt("id")); }
                if (cb != null) cb.on(m);
                break;
            }
            case "event": {
                JSONObject ev = m.optJSONObject("event");
                JSONObject d = ev == null ? null : ev.optJSONObject("data");
                JSONObject n = d == null ? null : d.optJSONObject("new_state");
                if (n != null) {
                    states.put(n.optString("entity_id"), n);
                    main.post(lis::onStates);
                }
                break;
            }
            default:
        }
    }

    void send(JSONObject o, Cb cb) {
        try {
            WebSocket w = ws;
            if (w == null) return;
            int id;
            synchronized (pend) { id = idc++; if (cb != null) pend.put(id, cb); }
            o.put("id", id);
            w.send(o.toString());
        } catch (Exception ignored) { }
    }

    /** Llama un servicio de HA sobre una entidad (o sin entidad). */
    void call(String domain, String service, String entity, JSONObject data) {
        try {
            JSONObject o = new JSONObject().put("type", "call_service").put("domain", domain).put("service", service);
            o.put("service_data", data == null ? new JSONObject() : data);
            if (entity != null) o.put("target", new JSONObject().put("entity_id", entity));
            send(o, null);
        } catch (Exception ignored) { }
    }

    /** GET REST en hilo aparte; el callback llega en el hilo principal con el cuerpo o null si falla. */
    void get(String path, java.util.function.Consumer<String> cb) {
        final String b = base;
        new Thread(() -> {
            String out = null;
            try {
                Request rq = new Request.Builder().url(b + path).header("Authorization", "Bearer " + token()).build();
                try (Response r = http.newCall(rq).execute()) {
                    if (r.isSuccessful() && r.body() != null) out = r.body().string();
                }
            } catch (Exception ignored) { }
            final String res = out;
            main.post(() -> cb.accept(res));
        }).start();
    }

    // ---- utilidades de consulta ----
    JSONObject state(String entity) { return states.get(entity); }

    String name(JSONObject e) {
        JSONObject a = e.optJSONObject("attributes");
        String n = a == null ? "" : a.optString("friendly_name", "");
        return n.isEmpty() ? e.optString("entity_id") : n;
    }

    java.util.List<JSONObject> find(String domain, java.util.regex.Pattern re) {
        java.util.List<JSONObject> out = new java.util.ArrayList<>();
        for (JSONObject e : states.values()) {
            String id = e.optString("entity_id");
            if (!id.startsWith(domain + ".")) continue;
            if (re != null && !re.matcher(name(e)).find() && !re.matcher(id).find()) continue;
            out.add(e);
        }
        java.util.Collections.sort(out, (a, b) -> name(a).compareToIgnoreCase(name(b)));
        return out;
    }
}
