package pro.enriquez.vida.watch;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

/** Datos locales del reloj (notas, tareas, series del contador y recordatorios) en SharedPreferences. */
final class Store {
    private Store() {}

    private static SharedPreferences sp(Context c) { return c.getSharedPreferences("vw", Context.MODE_PRIVATE); }

    static JSONArray list(Context c, String k) {
        try { return new JSONArray(sp(c).getString(k, "[]")); } catch (Exception e) { return new JSONArray(); }
    }

    static void save(Context c, String k, JSONArray a) { sp(c).edit().putString(k, a.toString()).apply(); }

    static String getStr(Context c, String k, String d) { return sp(c).getString(k, d); }
    static void putStr(Context c, String k, String v) { sp(c).edit().putString(k, v).apply(); }

    static int getInt(Context c, String k, int d) { return sp(c).getInt(k, d); }
    static void putInt(Context c, String k, int v) { sp(c).edit().putInt(k, v).apply(); }

    static void remove(Context c, String k, int index) {
        JSONArray a = list(c, k), o = new JSONArray();
        for (int i = 0; i < a.length(); i++) if (i != index) o.put(a.opt(i));
        save(c, k, o);
    }

    // ---- recordatorios ----
    static int addReminder(Context c, long at, String text) {
        int id = getInt(c, "remId", 100) + 1;
        putInt(c, "remId", id);
        try {
            JSONArray a = list(c, "rems");
            a.put(new JSONObject().put("id", id).put("at", at).put("t", text));
            save(c, "rems", a);
        } catch (Exception ignored) { }
        schedule(c, id, at, text);
        return id;
    }

    static void deleteReminder(Context c, int id) {
        JSONArray a = list(c, "rems"), o = new JSONArray();
        for (int i = 0; i < a.length(); i++) if (a.optJSONObject(i).optInt("id") != id) o.put(a.opt(i));
        save(c, "rems", o);
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        am.cancel(pending(c, id, ""));
    }

    static PendingIntent pending(Context c, int id, String text) {
        Intent i = new Intent(c, AlarmReceiver.class).putExtra("id", id).putExtra("t", text);
        return PendingIntent.getBroadcast(c, id, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static void schedule(Context c, int id, long at, String text) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        PendingIntent pi = pending(c, id, text);
        // setAlarmClock no requiere el permiso de alarmas exactas y despierta el reloj a la hora justa.
        am.setAlarmClock(new AlarmManager.AlarmClockInfo(at, pi), pi);
    }

    static void rescheduleAll(Context c) {
        JSONArray a = list(c, "rems");
        long now = System.currentTimeMillis();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && o.optLong("at") > now) schedule(c, o.optInt("id"), o.optLong("at"), o.optString("t"));
        }
    }
}
