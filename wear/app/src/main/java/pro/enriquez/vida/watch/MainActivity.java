package pro.enriquez.vida.watch;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.CountDownTimer;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.speech.RecognizerIntent;
import android.text.InputType;
import android.util.Base64;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextClock;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.regex.Pattern;

public class MainActivity extends Activity implements Ha.Listener {
    static final int BG = 0xFF050D14, CARD = 0xFF10232F, ACC = 0xFF2BB5A8, TXT = 0xFFFFFFFF, DIM = 0xFF8FA6B3,
        WARN = 0xFFF2A33A, BAD = 0xFFFF6B7A, OK = 0xFF6FE3A0;
    static final Locale ES = new Locale("es", "CO");
    static final Pattern HIDE_CAL = Pattern.compile("holidays in|d[ií]as feriados|cumplea", Pattern.CASE_INSENSITIVE);
    static final int REQ_VOICE = 77;

    static final class Ev { long ms, end; boolean allDay; String title; }

    Ha ha;
    final Handler h = new Handler(Looper.getMainLooper());
    ScrollView sv;
    LinearLayout col;
    String scr = "home", arg = "";
    final ArrayDeque<String[]> stack = new ArrayDeque<>();
    JSONObject vida, cupones;
    final List<Ev> evs = new ArrayList<>();
    List<JSONObject> todo = new ArrayList<>();
    Consumer<String> voiceCb;
    boolean firstStates = true;
    int evGen = 0;
    long lastRefresh = 0;
    CountDownTimer rest;
    TextView restTv, cntTv;

    // ------------------------------------------------------------------ ciclo de vida
    @Override
    protected void onCreate(android.os.Bundle b) {
        super.onCreate(b);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(BG);
        sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(14), dp(34), dp(14), dp(44));
        sv.addView(col, new FrameLayout.LayoutParams(-1, -2));
        root.addView(sv, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        ha = new Ha(this, this);
        takeToken(getIntent());
        render();
    }

    void takeToken(Intent i) {
        if (i != null && i.hasExtra("token")) {
            Store.putStr(this, "token", i.getStringExtra("token").trim());
            i.removeExtra("token");
            ha.reconnect();
        }
    }

    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); takeToken(i); render(); }

    @Override protected void onStart() { super.onStart(); ha.start(); h.postDelayed(tick, 300000); }

    @Override protected void onStop() {
        super.onStop();
        ha.stop();
        firstStates = true;
        h.removeCallbacks(tick);
        if (rest != null) { rest.cancel(); rest = null; }
    }

    final Runnable tick = () -> { loadEvents(); loadTodo(); h.postDelayed(this.tickRef(), 300000); };
    private Runnable tickRef() { return tick; }

    @Override public void onBackPressed() { back(); }

    @Override
    public boolean onGenericMotionEvent(MotionEvent e) {
        if (e.getAction() == MotionEvent.ACTION_SCROLL && e.getSource() == InputDevice.SOURCE_ROTARY_ENCODER) {
            float d = -e.getAxisValue(MotionEvent.AXIS_SCROLL) * ViewConfiguration.get(this).getScaledVerticalScrollFactor();
            sv.scrollBy(0, Math.round(d));
            return true;
        }
        return super.onGenericMotionEvent(e);
    }

    // ------------------------------------------------------------------ navegación
    void go(String s, String a) {
        stack.push(new String[]{scr, arg});
        scr = s; arg = a;
        render();
        sv.scrollTo(0, 0);
    }

    void back() {
        if (stack.isEmpty()) { finish(); return; }
        String[] p = stack.pop();
        scr = p[0]; arg = p[1];
        render();
        sv.scrollTo(0, 0);
    }

    void backTo(String s) {
        while (!scr.equals(s) && !stack.isEmpty()) { String[] p = stack.pop(); scr = p[0]; arg = p[1]; }
        render();
        sv.scrollTo(0, 0);
    }

    boolean live() {
        switch (scr) { case "home": case "casa": case "bartolo": case "moto": case "recompras": case "cupones": case "calendario": case "conexion": return true; default: return false; }
    }

    void softRefresh() {
        if (!live()) return;
        long now = System.currentTimeMillis();
        h.removeCallbacks(refresh);
        h.postDelayed(refresh, Math.max(400, 2000 - (now - lastRefresh)));
    }

    final Runnable refresh = () -> {
        lastRefresh = System.currentTimeMillis();
        if (!live()) return;
        final int y = sv.getScrollY();
        render();
        sv.post(() -> sv.scrollTo(0, y));
    };

    // ------------------------------------------------------------------ Ha.Listener
    @Override public void onStatus(String s) { if (scr.equals("home") || scr.equals("conexion")) softRefresh(); }

    @Override public void onStates() {
        if (firstStates && ha.ready) { firstStates = false; loadEvents(); loadTodo(); }
        softRefresh();
    }

    @Override public void onUser(String key, JSONObject v) {
        if (key.equals("vida_data")) { vida = v; loadEvents(); } else cupones = v;
        softRefresh();
    }

    // ------------------------------------------------------------------ datos
    void loadTodo() {
        if (!ha.ready) return;
        String e = todoEnt();
        if (e == null) return;
        try {
            ha.send(new JSONObject().put("type", "todo/item/list").put("entity_id", e), r -> {
                JSONObject res = r.optJSONObject("result");
                JSONArray a = res == null ? null : res.optJSONArray("items");
                List<JSONObject> out = new ArrayList<>();
                if (a != null) for (int i = 0; i < a.length(); i++) out.add(a.optJSONObject(i));
                h.post(() -> { todo = out; softRefresh(); });
            });
        } catch (Exception ignored) { }
    }

    String todoEnt() {
        List<JSONObject> l = ha.find("todo", Pattern.compile("lista de la compra|shopping", Pattern.CASE_INSENSITIVE));
        if (l.isEmpty()) l = ha.find("todo", null);
        return l.isEmpty() ? null : l.get(0).optString("entity_id");
    }

    boolean calHidden(JSONObject cal) {
        String id = cal.optString("entity_id");
        JSONObject hid = vida == null ? null : vida.optJSONObject("hid");
        if (hid != null && hid.has(id)) return hid.optBoolean(id);
        return HIDE_CAL.matcher(ha.name(cal)).find();
    }

    void loadEvents() {
        if (!ha.ready) return;
        final int g = ++evGen;
        final ZonedDateTime s = LocalDate.now().atStartOfDay(ZoneId.systemDefault());
        final String q;
        try {
            q = "?start=" + URLEncoder.encode(DateTimeFormatter.ISO_INSTANT.format(s.toInstant()), "UTF-8")
                + "&end=" + URLEncoder.encode(DateTimeFormatter.ISO_INSTANT.format(s.plusDays(8).toInstant()), "UTF-8");
        } catch (Exception e) { return; }
        final List<Ev> acc = new ArrayList<>();
        final List<JSONObject> cals = new ArrayList<>();
        for (JSONObject c : ha.find("calendar", null)) if (!calHidden(c)) cals.add(c);
        if (cals.isEmpty()) { evs.clear(); return; }
        final int[] left = {cals.size()};
        for (JSONObject c : cals) {
            ha.get("/api/calendars/" + c.optString("entity_id") + q, body -> {
                if (g != evGen) return;
                try {
                    if (body != null) {
                        JSONArray a = new JSONArray(body);
                        for (int i = 0; i < a.length(); i++) {
                            JSONObject o = a.optJSONObject(i);
                            JSONObject st = o.optJSONObject("start"), en = o.optJSONObject("end");
                            if (st == null) continue;
                            Ev ev = new Ev();
                            ev.title = o.optString("summary", "(sin título)");
                            ev.allDay = st.has("date");
                            ev.ms = ev.allDay ? LocalDate.parse(st.optString("date")).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
                                : OffsetDateTime.parse(st.optString("dateTime")).toInstant().toEpochMilli();
                            ev.end = en == null ? ev.ms : (en.has("date") ? LocalDate.parse(en.optString("date")).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
                                : OffsetDateTime.parse(en.optString("dateTime")).toInstant().toEpochMilli());
                            acc.add(ev);
                        }
                    }
                } catch (Exception ignored) { }
                if (--left[0] == 0) {
                    Collections.sort(acc, (x, y) -> Long.compare(x.ms, y.ms));
                    evs.clear();
                    long now = System.currentTimeMillis();
                    for (Ev e : acc) if (e.end > now) evs.add(e);
                    softRefresh();
                }
            });
        }
    }

    static long dleft(String d) {
        try { return ChronoUnit.DAYS.between(LocalDate.now(), LocalDate.parse(d)); } catch (Exception e) { return 9999; }
    }

    static String rel(long d) { return d < 0 ? "ya pasó" : d == 0 ? "hoy" : d == 1 ? "mañana" : "en " + d + " d"; }

    List<JSONObject> vidaItems() {
        List<JSONObject> out = new ArrayList<>();
        JSONArray a = vida == null ? null : vida.optJSONArray("items");
        if (a != null) for (int i = 0; i < a.length(); i++) if (a.optJSONObject(i) != null) out.add(a.optJSONObject(i));
        return out;
    }

    List<JSONObject> cuponList() {
        List<JSONObject> out = new ArrayList<>();
        JSONArray a = cupones == null ? null : cupones.optJSONArray("list");
        if (a != null) for (int i = 0; i < a.length(); i++) if (a.optJSONObject(i) != null) out.add(a.optJSONObject(i));
        Collections.sort(out, (x, y) -> {
            String dx = x.optString("d", ""), dy = y.optString("d", "");
            return (dx.isEmpty() ? "9999" : dx).compareTo(dy.isEmpty() ? "9999" : dy);
        });
        return out;
    }

    boolean cuponAlive(JSONObject c) { String d = c.optString("d", ""); return d.isEmpty() || dleft(d) >= 0; }

    // ------------------------------------------------------------------ UI helpers
    int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    TextView tv(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    void bg(View v, int color, int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radius);
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), g, null));
    }

    LinearLayout.LayoutParams lp(int top, int bottom) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(top);
        p.bottomMargin = dp(bottom);
        return p;
    }

    void title(String s) {
        TextView t = tv(s, 17, ACC, true);
        t.setGravity(Gravity.CENTER);
        col.addView(t, lp(0, 8));
    }

    void label(String s) {
        TextView t = tv(s, 10, DIM, true);
        t.setGravity(Gravity.CENTER);
        t.setLetterSpacing(0.12f);
        col.addView(t, lp(10, 4));
    }

    void hint(String s) {
        TextView t = tv(s, 11, DIM, false);
        t.setGravity(Gravity.CENTER);
        col.addView(t, lp(4, 4));
    }

    View row(String ic, String t, String s, String r, int rc, Runnable click) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setPadding(dp(12), dp(10), dp(12), dp(10));
        if (ic != null) {
            TextView i = tv(ic, 20, TXT, false);
            i.setPadding(0, 0, dp(9), 0);
            l.addView(i);
        }
        LinearLayout m = new LinearLayout(this);
        m.setOrientation(LinearLayout.VERTICAL);
        TextView a = tv(t, 14, TXT, true);
        a.setMaxLines(2);
        a.setEllipsize(android.text.TextUtils.TruncateAt.END);
        m.addView(a);
        if (s != null && !s.isEmpty()) {
            TextView b = tv(s, 11, DIM, false);
            b.setMaxLines(2);
            b.setEllipsize(android.text.TextUtils.TruncateAt.END);
            m.addView(b);
        }
        l.addView(m, new LinearLayout.LayoutParams(0, -2, 1));
        if (r != null) {
            TextView x = tv(r, 12, rc, true);
            x.setPadding(dp(8), 0, 0, 0);
            l.addView(x);
        }
        bg(l, CARD, dp(22));
        if (click != null) l.setOnClickListener(v -> click.run());
        col.addView(l, lp(0, 6));
        return l;
    }

    TextView pill(String t, int color, Runnable click) {
        TextView p = tv(t, 14, color == ACC || color == BAD ? 0xFF03121A : TXT, true);
        p.setGravity(Gravity.CENTER);
        p.setMinHeight(dp(44));
        p.setPadding(dp(14), dp(8), dp(14), dp(8));
        bg(p, color, dp(24));
        p.setOnClickListener(v -> click.run());
        col.addView(p, lp(0, 6));
        return p;
    }

    View bar(int pct, int color) {
        LinearLayout b = new LinearLayout(this);
        b.setWeightSum(100);
        bg(b, 0xFF1B3646, dp(5));
        View f = new View(this);
        bg(f, color, dp(5));
        b.addView(f, new LinearLayout.LayoutParams(0, dp(8), Math.max(2, Math.min(100, pct))));
        col.addView(b, new LinearLayout.LayoutParams(-1, dp(8)));
        return b;
    }

    void spacer(int d) { col.addView(new View(this), new LinearLayout.LayoutParams(-1, dp(d))); }

    void haptic(View v) { v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); }

    void vibrate(long ms) {
        Vibrator v = (Vibrator) getSystemService(VIBRATOR_SERVICE);
        if (v != null) v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE));
    }

    String fmtTime(long ms) { return new SimpleDateFormat("h:mm a", ES).format(new Date(ms)); }

    // ------------------------------------------------------------------ voz / texto
    void listen(String prompt, Consumer<String> cb) {
        voiceCb = cb;
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "es-CO")
            .putExtra(RecognizerIntent.EXTRA_PROMPT, prompt);
        try { startActivityForResult(i, REQ_VOICE); } catch (ActivityNotFoundException e) { askText(prompt, cb); }
    }

    void askText(String prompt, Consumer<String> cb) {
        final EditText et = new EditText(this);
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        et.setSingleLine(false);
        new AlertDialog.Builder(this).setTitle(prompt).setView(et)
            .setPositiveButton("OK", (d, w) -> { String t = et.getText().toString().trim(); if (!t.isEmpty()) cb.accept(t); })
            .setNegativeButton("Cancelar", null).show();
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_VOICE && res == RESULT_OK && data != null && voiceCb != null) {
            ArrayList<String> r = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
            if (r != null && !r.isEmpty()) {
                String t = r.get(0).trim();
                if (!t.isEmpty()) { t = t.substring(0, 1).toUpperCase(ES) + t.substring(1); voiceCb.accept(t); }
            }
        }
    }

    // ------------------------------------------------------------------ render
    void render() {
        col.removeAllViews();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        restTv = null; cntTv = null;
        switch (scr) {
            case "casa": sCasa(); break;
            case "bartolo": sBartolo(); break;
            case "calendario": sCalendario(); break;
            case "recompras": sRecompras(); break;
            case "cupones": sCupones(); break;
            case "cupon": sCupon(); break;
            case "moto": sMoto(); break;
            case "notas": sNotas(); break;
            case "nota": sNota(); break;
            case "tareas": sTareas(); break;
            case "contador": sContador(); break;
            case "recordatorios": sRecordatorios(); break;
            case "remnew": sRemNew(); break;
            case "remlbl": sRemLbl(); break;
            case "rem": sRem(); break;
            case "conexion": sConexion(); break;
            default: sHome();
        }
    }

    // ------------------------------------------------------------------ Inicio
    void sHome() {
        TextClock c = new TextClock(this);
        c.setFormat12Hour("h:mm");
        c.setFormat24Hour("HH:mm");
        c.setTextSize(46);
        c.setTextColor(TXT);
        c.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        c.setGravity(Gravity.CENTER);
        col.addView(c, lp(0, 0));
        TextView d = tv(new SimpleDateFormat("EEEE d 'de' MMMM", ES).format(new Date()), 12, DIM, false);
        d.setGravity(Gravity.CENTER);
        col.addView(d, lp(0, 2));
        int sc = ha.ready ? OK : (ha.status.startsWith("Token") || ha.status.startsWith("Falta") ? BAD : WARN);
        TextView st = tv("● " + (ha.ready ? "Vida conectada" : ha.status), 10, sc, false);
        st.setGravity(Gravity.CENTER);
        col.addView(st, lp(0, 8));

        // Resumen "Hoy"
        List<String[]> lines = hoy();
        if (!lines.isEmpty()) {
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(14), dp(10), dp(14), dp(10));
            bg(card, CARD, dp(22));
            for (String[] ln : lines) {
                TextView t = tv(ln[0] + "  " + ln[1], 12, ln.length > 2 ? Integer.parseInt(ln[2]) : TXT, false);
                t.setPadding(0, dp(2), 0, dp(2));
                card.addView(t);
            }
            col.addView(card, lp(0, 8));
        }

        label("VIDA");
        int on = 0;
        for (JSONObject e : lights()) if ("on".equals(e.optString("state"))) on++;
        row("🏠", "Casa", ha.ready ? on + " encendidas" : null, null, 0, () -> go("casa", ""));
        JSONObject bv = bartolo();
        row("🤖", "Bartolo", bv == null ? null : stm(bv.optString("state")), null, 0, () -> go("bartolo", ""));
        row("📅", "Calendario", evs.isEmpty() ? null : evs.size() + " próximos", null, 0, () -> go("calendario", ""));
        int pend = 0;
        for (JSONObject t : todo) if (!"completed".equals(t.optString("status"))) pend++;
        row("🛒", "Recompras", pend > 0 ? pend + " por comprar" : null, null, 0, () -> go("recompras", ""));
        int cv = 0;
        for (JSONObject c2 : cuponList()) if (cuponAlive(c2)) cv++;
        row("🎟", "Cupones", cv > 0 ? cv + " vigentes" : null, null, 0, () -> go("cupones", ""));
        row("🏍", "Moto", null, null, 0, () -> go("moto", ""));

        label("PRODUCTIVIDAD");
        row("🎙", "Notas", Store.list(this, "notes").length() + " guardadas", null, 0, () -> go("notas", ""));
        int tp = 0;
        JSONArray ts = Store.list(this, "tasks");
        for (int i = 0; i < ts.length(); i++) if (!ts.optJSONObject(i).optBoolean("d")) tp++;
        row("✅", "Tareas", tp + " pendientes", null, 0, () -> go("tareas", ""));
        row("🔢", "Contador", "repeticiones y series", null, 0, () -> go("contador", ""));
        row("⏰", "Recordatorios", Store.list(this, "rems").length() + " activos", null, 0, () -> go("recordatorios", ""));

        label("AJUSTES");
        row("⚙", "Conexión", ha.ready ? "Conectado" : ha.status, null, 0, () -> go("conexion", ""));
    }

    List<String[]> hoy() {
        List<String[]> out = new ArrayList<>();
        if (!ha.ready && vida == null) return out;
        if (!evs.isEmpty()) {
            Ev e = evs.get(0);
            long d = ChronoUnit.DAYS.between(LocalDate.now(), java.time.Instant.ofEpochMilli(e.ms).atZone(ZoneId.systemDefault()).toLocalDate());
            String when = (d <= 0 ? "" : rel(d) + " ") + (e.allDay ? "" : fmtTime(e.ms) + " ");
            out.add(new String[]{"📅", when + e.title});
        }
        for (JSONObject it : vidaItems()) {
            if ("aseo".equals(it.optString("cat")) && Pattern.compile("basura", Pattern.CASE_INSENSITIVE).matcher(it.optString("name")).find()) {
                long d = dleft(it.optString("date"));
                String tm = it.optString("time", "");
                out.add(new String[]{"🗑", "Basura " + rel(d) + (d == 0 && !tm.isEmpty() ? " " + tm : ""), d <= 0 ? String.valueOf(WARN) : String.valueOf(TXT)});
                break;
            }
        }
        JSONObject near = null;
        long nd = 15;
        for (JSONObject it : vidaItems()) {
            String c = it.optString("cat");
            if (!(c.equals("sub") || c.equals("moto") || c.equals("barb"))) continue;
            long d = dleft(it.optString("date"));
            if (d >= 0 && d < nd) { nd = d; near = it; }
        }
        if (near != null) out.add(new String[]{"💳", near.optString("name") + " " + rel(nd)});
        for (JSONObject c : cuponList()) {
            String dd = c.optString("d", "");
            if (!dd.isEmpty() && dleft(dd) >= 0 && dleft(dd) <= 14) { out.add(new String[]{"🎟", c.optString("n") + " " + rel(dleft(dd)), String.valueOf(WARN)}); break; }
        }
        return out;
    }

    // ------------------------------------------------------------------ Casa
    List<JSONObject> lights() {
        List<JSONObject> out = new ArrayList<>(ha.find("light", null));
        out.addAll(ha.find("switch", null));
        List<JSONObject> f = new ArrayList<>();
        for (JSONObject e : out) if (!"unavailable".equals(e.optString("state"))) f.add(e);
        return f;
    }

    void sCasa() {
        title("Casa");
        if (!ha.ready) { hint("Sin conexión con Vida"); return; }
        List<JSONObject> l = lights();
        if (l.isEmpty()) hint("No hay luces ni interruptores");
        // encendidos primero
        Collections.sort(l, (a, b) -> {
            int x = "on".equals(a.optString("state")) ? 0 : 1, y = "on".equals(b.optString("state")) ? 0 : 1;
            return x != y ? x - y : ha.name(a).compareToIgnoreCase(ha.name(b));
        });
        for (JSONObject e : l) {
            final String id = e.optString("entity_id");
            boolean on = "on".equals(e.optString("state"));
            row(id.startsWith("light.") ? "💡" : "🔌", ha.name(e), null, on ? "Encendido" : "Apagado", on ? OK : DIM, () -> {
                ha.call("homeassistant", "toggle", id, null);
                try {
                    JSONObject cur = ha.state(id);
                    if (cur != null) cur.put("state", "on".equals(cur.optString("state")) ? "off" : "on");
                } catch (Exception ignored) { }
                render();
            });
        }
    }

    // ------------------------------------------------------------------ Bartolo
    JSONObject bartolo() {
        List<JSONObject> l = ha.find("vacuum", Pattern.compile("bartolo", Pattern.CASE_INSENSITIVE));
        if (l.isEmpty()) l = ha.find("vacuum", null);
        return l.isEmpty() ? null : l.get(0);
    }

    static String stm(String s) {
        switch (s) {
            case "cleaning": return "Limpiando";
            case "docked": return "En la base";
            case "returning": return "Volviendo";
            case "paused": return "En pausa";
            case "idle": return "Inactivo";
            case "error": return "Error";
            case "unavailable": return "No disponible";
            default: return s;
        }
    }

    void sBartolo() {
        title("Bartolo");
        JSONObject v = bartolo();
        if (v == null) { hint(ha.ready ? "No encontré la aspiradora" : "Sin conexión con Vida"); return; }
        final String id = v.optString("entity_id");
        JSONObject a = v.optJSONObject("attributes");
        double bat = Double.NaN;
        if (a != null && a.has("battery_level")) bat = a.optDouble("battery_level");
        else {
            List<JSONObject> b = ha.find("sensor", Pattern.compile("bartolo.*bater|bater.*bartolo", Pattern.CASE_INSENSITIVE));
            if (!b.isEmpty()) try { bat = Double.parseDouble(b.get(0).optString("state")); } catch (Exception ignored) { }
        }
        TextView st = tv(stm(v.optString("state")), 22, TXT, true);
        st.setGravity(Gravity.CENTER);
        col.addView(st, lp(0, 2));
        if (!Double.isNaN(bat)) {
            TextView b = tv("Batería " + Math.round(bat) + " %", 12, DIM, false);
            b.setGravity(Gravity.CENTER);
            col.addView(b, lp(0, 4));
            bar((int) Math.round(bat), bat <= 20 ? BAD : ACC);
            spacer(10);
        }
        pill("▶  Iniciar", ACC, () -> { ha.call("vacuum", "start", id, null); hint2("Enviado"); });
        pill("⏸  Pausar", CARD, () -> { ha.call("vacuum", "pause", id, null); hint2("Enviado"); });
        pill("🏠  A la base", CARD, () -> { ha.call("vacuum", "return_to_base", id, null); hint2("Enviado"); });
        pill("📍  Localizar", CARD, () -> { ha.call("vacuum", "locate", id, null); hint2("Enviado"); });
    }

    void hint2(String s) { vibrate(40); android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show(); }

    // ------------------------------------------------------------------ Calendario
    void sCalendario() {
        title("Calendario");
        if (!ha.ready) { hint("Sin conexión con Vida"); return; }
        if (evs.isEmpty()) { hint("Sin eventos en los próximos 7 días"); return; }
        LocalDate last = null;
        for (Ev e : evs) {
            LocalDate d = java.time.Instant.ofEpochMilli(Math.max(e.ms, System.currentTimeMillis() - 1)).atZone(ZoneId.systemDefault()).toLocalDate();
            if (e.ms < System.currentTimeMillis()) d = LocalDate.now();
            if (!d.equals(last)) {
                long n = ChronoUnit.DAYS.between(LocalDate.now(), d);
                label(n == 0 ? "HOY" : n == 1 ? "MAÑANA" : new SimpleDateFormat("EEE d MMM", ES).format(java.sql.Date.valueOf(d.toString())).toUpperCase(ES));
                last = d;
            }
            row(null, e.title, e.allDay ? "Todo el día" : fmtTime(e.ms), null, 0, null);
        }
    }

    // ------------------------------------------------------------------ Recompras
    void sRecompras() {
        title("Recompras");
        if (!ha.ready) { hint("Sin conexión con Vida"); return; }
        final String ent = todoEnt();
        if (ent == null) { hint("No hay lista de compras en Home Assistant"); return; }
        pill("🎙  Agregar", ACC, () -> listen("¿Qué falta comprar?", t -> {
            try { ha.call("todo", "add_item", ent, new JSONObject().put("item", t)); } catch (Exception ignored) { }
            h.postDelayed(this::loadTodo, 600);
            hint2("Agregado: " + t);
        }));
        int n = 0;
        for (JSONObject t : todo) {
            if ("completed".equals(t.optString("status"))) continue;
            n++;
            final String uid = t.optString("uid", t.optString("summary"));
            row("○", t.optString("summary"), null, null, 0, () -> {
                try { ha.call("todo", "update_item", ent, new JSONObject().put("item", uid).put("status", "completed")); } catch (Exception ignored) { }
                try { for (JSONObject x : todo) if (uid.equals(x.optString("uid", x.optString("summary")))) x.put("status", "completed"); } catch (Exception ignored) { }
                h.postDelayed(this::loadTodo, 700);
                haptic(col);
                render();
            });
        }
        if (n == 0) hint("Todo comprado ✓");
        else hint("Toca un ítem para marcarlo");
    }

    // ------------------------------------------------------------------ Cupones
    void sCupones() {
        title("Cupones");
        List<JSONObject> l = cuponList();
        if (l.isEmpty()) { hint(ha.ready ? "Aún no tienes cupones. Agrégalos desde Vida en el celular." : "Sin conexión con Vida"); return; }
        for (JSONObject c : l) {
            final String id = c.optString("id");
            String d = c.optString("d", "");
            long dl = d.isEmpty() ? 9999 : dleft(d);
            String badge = d.isEmpty() ? "sin fecha" : dl < 0 ? "venció" : dl == 0 ? "hoy" : dl <= 7 ? dl + " d" : d.substring(5);
            int bc = d.isEmpty() ? DIM : dl < 0 ? BAD : dl <= 7 ? WARN : DIM;
            row("🎟", c.optString("n"), null, badge, bc, () -> go("cupon", id));
        }
    }

    void sCupon() {
        JSONObject c = null;
        for (JSONObject x : cuponList()) if (x.optString("id").equals(arg)) c = x;
        if (c == null) { hint("Cupón no encontrado"); return; }
        title(c.optString("n"));
        String d = c.optString("d", "");
        if (!d.isEmpty()) {
            TextView t = tv("Vence " + d + " · " + rel(dleft(d)), 12, dleft(d) < 0 ? BAD : DIM, false);
            t.setGravity(Gravity.CENTER);
            col.addView(t, lp(0, 6));
        }
        String img = c.optString("img", "");
        if (img.startsWith("data:image")) {
            try {
                byte[] b = Base64.decode(img.substring(img.indexOf(',') + 1), Base64.DEFAULT);
                Bitmap bm = BitmapFactory.decodeByteArray(b, 0, b.length);
                ImageView iv = new ImageView(this);
                iv.setImageBitmap(bm);
                iv.setAdjustViewBounds(true);
                iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                col.addView(iv, new LinearLayout.LayoutParams(-1, -2));
            } catch (Exception e) { hint("No pude mostrar la foto"); }
        } else hint("Este cupón no tiene foto");
    }

    // ------------------------------------------------------------------ Moto
    double stNum(String ent) {
        JSONObject e = ha.state(ent);
        if (e == null) return Double.NaN;
        try { return Double.parseDouble(e.optString("state")); } catch (Exception x) { return Double.NaN; }
    }

    void sMoto() {
        title("Moto · Apache");
        JSONObject M = vida == null ? null : vida.optJSONObject("moto");
        double odo = stNum("input_number.moto_odo"), tf = stNum("input_number.moto_trip_gasolina"), to = stNum("input_number.moto_trip_aceite");
        if (Double.isNaN(odo) && M != null) odo = M.optDouble("odo", Double.NaN);
        if (Double.isNaN(tf) && M != null) tf = M.optDouble("tripFuel", Double.NaN);
        if (Double.isNaN(to) && M != null) to = M.optDouble("tripOil", Double.NaN);
        if (Double.isNaN(odo)) { hint(ha.ready ? "Aún no hay datos de la moto" : "Sin conexión con Vida"); return; }
        double range = M != null ? M.optDouble("range", 320) : 320, oilEvery = M != null ? M.optDouble("oilEvery", 3000) : 3000;
        TextView o = tv(String.format(ES, "%,d km", Math.round(odo)), 26, TXT, true);
        o.setGravity(Gravity.CENTER);
        col.addView(o, lp(0, 0));
        TextView ol = tv("Odómetro", 11, DIM, false);
        ol.setGravity(Gravity.CENTER);
        col.addView(ol, lp(0, 10));
        if (!Double.isNaN(tf)) {
            int pct = (int) Math.round(Math.max(0, range - tf) * 100 / range);
            TextView g = tv("Gasolina " + pct + " %", 13, TXT, true);
            col.addView(g, lp(0, 4));
            bar(pct, pct <= 20 ? BAD : ACC);
            spacer(10);
        }
        if (!Double.isNaN(to)) {
            long left = Math.round(oilEvery - to);
            row("🛢", "Cambio de aceite", null, left <= 0 ? "Ya toca" : "en " + left + " km", left <= 300 ? BAD : DIM, null);
        }
        for (JSONObject it : vidaItems()) {
            if ("moto".equals(it.optString("cat")) && !it.optString("date", "").isEmpty()) {
                long d = dleft(it.optString("date"));
                row(null, it.optString("name"), null, rel(d), d <= 15 ? WARN : DIM, null);
            }
        }
    }

    // ------------------------------------------------------------------ Notas
    void sNotas() {
        title("Notas");
        pill("🎙  Nueva nota", ACC, () -> listen("Di tu nota", t -> {
            try {
                JSONArray a = Store.list(this, "notes");
                a.put(new JSONObject().put("t", t).put("at", System.currentTimeMillis()));
                Store.save(this, "notes", a);
            } catch (Exception ignored) { }
            render();
        }));
        JSONArray a = Store.list(this, "notes");
        if (a.length() == 0) hint("Sin notas");
        for (int i = a.length() - 1; i >= 0; i--) {
            final int idx = i;
            JSONObject o = a.optJSONObject(i);
            row("📝", o.optString("t"), new SimpleDateFormat("d MMM · h:mm a", ES).format(new Date(o.optLong("at"))), null, 0, () -> go("nota", String.valueOf(idx)));
        }
    }

    void sNota() {
        int idx = Integer.parseInt(arg);
        JSONArray a = Store.list(this, "notes");
        if (idx >= a.length()) { back(); return; }
        final JSONObject o = a.optJSONObject(idx);
        title("Nota");
        TextView t = tv(o.optString("t"), 15, TXT, false);
        t.setPadding(dp(4), 0, dp(4), dp(8));
        col.addView(t, lp(0, 4));
        pill("✅  Pasar a tareas", CARD, () -> {
            try {
                JSONArray ts = Store.list(this, "tasks");
                ts.put(new JSONObject().put("t", o.optString("t")).put("d", false));
                Store.save(this, "tasks", ts);
            } catch (Exception ignored) { }
            hint2("Agregada a tareas");
        });
        pill("🗑  Eliminar", BAD, () -> { Store.remove(this, "notes", idx); back(); });
    }

    // ------------------------------------------------------------------ Tareas
    void sTareas() {
        title("Tareas");
        pill("🎙  Nueva tarea", ACC, () -> listen("¿Qué tarea?", t -> {
            try {
                JSONArray a = Store.list(this, "tasks");
                a.put(new JSONObject().put("t", t).put("d", false));
                Store.save(this, "tasks", a);
            } catch (Exception ignored) { }
            render();
        }));
        JSONArray a = Store.list(this, "tasks");
        boolean anyDone = false;
        if (a.length() == 0) hint("Sin tareas");
        for (int i = 0; i < a.length(); i++) {
            final int idx = i;
            final JSONObject o = a.optJSONObject(i);
            boolean d = o.optBoolean("d");
            anyDone |= d;
            View r = row(d ? "☑" : "☐", o.optString("t"), null, null, 0, () -> {
                try {
                    JSONArray cur = Store.list(this, "tasks");
                    JSONObject x = cur.optJSONObject(idx);
                    x.put("d", !x.optBoolean("d"));
                    Store.save(this, "tasks", cur);
                } catch (Exception ignored) { }
                haptic(col);
                render();
            });
            r.setAlpha(d ? 0.45f : 1f);
            r.setOnLongClickListener(v -> { Store.remove(this, "tasks", idx); vibrate(60); render(); return true; });
        }
        if (anyDone) pill("Limpiar hechas", CARD, () -> {
            JSONArray cur = Store.list(this, "tasks"), out = new JSONArray();
            for (int i = 0; i < cur.length(); i++) if (!cur.optJSONObject(i).optBoolean("d")) out.put(cur.opt(i));
            Store.save(this, "tasks", out);
            render();
        });
        if (a.length() > 0) hint("Toca para marcar · mantén pulsado para borrar");
    }

    // ------------------------------------------------------------------ Contador
    void sContador() {
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        title("Contador");
        final int[] n = {Store.getInt(this, "cnt", 0)};
        cntTv = tv(String.valueOf(n[0]), 64, TXT, true);
        cntTv.setGravity(Gravity.CENTER);
        FrameLayout big = new FrameLayout(this);
        bg(big, CARD, dp(40));
        big.addView(cntTv, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        cntTv.setGravity(Gravity.CENTER);
        big.setOnClickListener(v -> {
            n[0]++;
            Store.putInt(this, "cnt", n[0]);
            cntTv.setText(String.valueOf(n[0]));
            haptic(v);
        });
        col.addView(big, new LinearLayout.LayoutParams(-1, dp(120)));
        TextView t = tv("Toca el recuadro para sumar", 10, DIM, false);
        t.setGravity(Gravity.CENTER);
        col.addView(t, lp(2, 6));

        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        TextView minus = tv("−1", 15, TXT, true), serie = tv("Serie ✓", 14, 0xFF03121A, true), zero = tv("0", 15, TXT, true);
        for (TextView x : new TextView[]{minus, serie, zero}) { x.setGravity(Gravity.CENTER); x.setMinHeight(dp(44)); }
        bg(minus, CARD, dp(22)); bg(serie, ACC, dp(22)); bg(zero, CARD, dp(22));
        minus.setOnClickListener(v -> { if (n[0] > 0) { n[0]--; Store.putInt(this, "cnt", n[0]); cntTv.setText(String.valueOf(n[0])); } });
        zero.setOnClickListener(v -> { n[0] = 0; Store.putInt(this, "cnt", 0); cntTv.setText("0"); });
        serie.setOnClickListener(v -> {
            if (n[0] <= 0) return;
            JSONArray s = Store.list(this, "ser");
            s.put(n[0]);
            Store.save(this, "ser", s);
            n[0] = 0;
            Store.putInt(this, "cnt", 0);
            haptic(v);
            startRest();
            render();
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        });
        r.addView(minus, new LinearLayout.LayoutParams(0, -2, 1));
        r.addView(serie, new LinearLayout.LayoutParams(0, -2, 2));
        r.addView(zero, new LinearLayout.LayoutParams(0, -2, 1));
        ((LinearLayout.LayoutParams) minus.getLayoutParams()).rightMargin = dp(6);
        ((LinearLayout.LayoutParams) zero.getLayoutParams()).leftMargin = dp(6);
        col.addView(r, lp(0, 8));

        restTv = tv("", 18, WARN, true);
        restTv.setGravity(Gravity.CENTER);
        col.addView(restTv, lp(0, 4));
        if (rest != null) restTv.setText("Descanso…");

        JSONArray s = Store.list(this, "ser");
        if (s.length() > 0) {
            StringBuilder sb = new StringBuilder();
            int total = 0;
            for (int i = 0; i < s.length(); i++) { total += s.optInt(i); if (i >= Math.max(0, s.length() - 8)) sb.append(sb.length() > 0 ? " · " : "").append(s.optInt(i)); }
            TextView st = tv("Series: " + sb + "\nTotal: " + total + " en " + s.length() + " series", 12, TXT, false);
            st.setGravity(Gravity.CENTER);
            col.addView(st, lp(0, 6));
            pill("Borrar series", CARD, () -> { Store.save(this, "ser", new JSONArray()); render(); getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); });
        }
        final int rs = Store.getInt(this, "restS", 60);
        pill("⏱  Descanso: " + rs + " s", CARD, () -> {
            int nx = rs == 30 ? 60 : rs == 60 ? 90 : rs == 90 ? 120 : 30;
            Store.putInt(this, "restS", nx);
            render();
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        });
    }

    void startRest() {
        if (rest != null) rest.cancel();
        final int secs = Store.getInt(this, "restS", 60);
        rest = new CountDownTimer(secs * 1000L, 250) {
            @Override public void onTick(long ms) {
                if (restTv != null) restTv.setText("Descanso " + (ms / 1000 + 1) + " s");
            }
            @Override public void onFinish() {
                rest = null;
                if (restTv != null) restTv.setText("¡Siguiente serie!");
                Vibrator v = (Vibrator) getSystemService(VIBRATOR_SERVICE);
                if (v != null) v.vibrate(VibrationEffect.createWaveform(new long[]{0, 300, 150, 300, 150, 500}, -1));
            }
        }.start();
    }

    // ------------------------------------------------------------------ Recordatorios
    void sRecordatorios() {
        title("Recordatorios");
        pill("➕  Nuevo", ACC, () -> go("remnew", ""));
        JSONArray a = Store.list(this, "rems");
        List<JSONObject> l = new ArrayList<>();
        long now = System.currentTimeMillis();
        for (int i = 0; i < a.length(); i++) if (a.optJSONObject(i).optLong("at") > now) l.add(a.optJSONObject(i));
        Collections.sort(l, (x, y) -> Long.compare(x.optLong("at"), y.optLong("at")));
        if (l.isEmpty()) hint("Sin recordatorios activos");
        for (JSONObject o : l) {
            final int id = o.optInt("id");
            long at = o.optLong("at");
            long mins = Math.max(1, (at - now) / 60000);
            String in = mins < 60 ? "en " + mins + " min" : "en " + (mins / 60) + " h " + (mins % 60) + " min";
            String t = o.optString("t");
            row("⏰", t.isEmpty() ? "Recordatorio" : t, fmtTime(at) + " · " + in, null, 0, () -> go("rem", String.valueOf(id)));
        }
    }

    void sRemNew() {
        title("¿En cuánto tiempo?");
        int[] mins = {5, 10, 15, 30, 45, 60, 90, 120, 180};
        for (int m : mins) {
            final int mm = m;
            String lbl = m < 60 ? m + " minutos" : m == 60 ? "1 hora" : (m / 60.0 == m / 60 ? (m / 60) + " horas" : "1 h 30 min");
            pill(lbl, CARD, () -> go("remlbl", String.valueOf(System.currentTimeMillis() + mm * 60000L)));
        }
    }

    void sRemLbl() {
        title("¿Con una nota?");
        final long at = Long.parseLong(arg);
        pill("🎙  Decir nota", ACC, () -> listen("¿Qué te recuerdo?", t -> createReminder(at, t)));
        pill("Sin nota", CARD, () -> createReminder(at, ""));
    }

    void createReminder(long at, String text) {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        Store.addReminder(this, at, text);
        hint2("Recordatorio a las " + fmtTime(at));
        backTo("recordatorios");
    }

    void sRem() {
        final int id = Integer.parseInt(arg);
        JSONObject o = null;
        JSONArray a = Store.list(this, "rems");
        for (int i = 0; i < a.length(); i++) if (a.optJSONObject(i).optInt("id") == id) o = a.optJSONObject(i);
        if (o == null) { back(); return; }
        title("Recordatorio");
        TextView t = tv(o.optString("t").isEmpty() ? "(sin nota)" : o.optString("t"), 16, TXT, true);
        t.setGravity(Gravity.CENTER);
        col.addView(t, lp(0, 4));
        TextView w = tv(fmtTime(o.optLong("at")), 14, DIM, false);
        w.setGravity(Gravity.CENTER);
        col.addView(w, lp(0, 10));
        pill("🗑  Eliminar", BAD, () -> { Store.deleteReminder(this, id); back(); });
    }

    // ------------------------------------------------------------------ Conexión
    void sConexion() {
        title("Conexión");
        TextView s = tv(ha.ready ? "Conectado a Vida" : ha.status, 16, ha.ready ? OK : WARN, true);
        s.setGravity(Gravity.CENTER);
        col.addView(s, lp(0, 4));
        if (ha.ready) hint(ha.base.replace("http://", ""));
        if (!ha.hasToken()) hint("Esta APK no incluye el token de Home Assistant.");
        pill("🔄  Reconectar", ACC, () -> { ha.reconnect(); render(); });
        hint("Vida Watch 1.0\nRed de casa o Tailscale");
    }
}
