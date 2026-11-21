package pro.enriquez.vida.watch;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import org.json.JSONArray;

public class AlarmReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        int id = i.getIntExtra("id", 0);
        String t = i.getStringExtra("t");
        if (t == null || t.isEmpty()) t = "Recordatorio";
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        NotificationChannel ch = new NotificationChannel("rem", "Recordatorios", NotificationManager.IMPORTANCE_HIGH);
        ch.enableVibration(true);
        ch.setVibrationPattern(new long[]{0, 400, 200, 400, 200, 600});
        nm.createNotificationChannel(ch);
        PendingIntent open = PendingIntent.getActivity(c, 0, new Intent(c, MainActivity.class),
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(c, "rem")
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle("Recordatorio").setContentText(t)
            .setStyle(new Notification.BigTextStyle().bigText(t))
            .setCategory(Notification.CATEGORY_REMINDER)
            .setContentIntent(open).setAutoCancel(true).build();
        nm.notify(id, n);
        // quitar de la lista local
        JSONArray a = Store.list(c, "rems"), o = new JSONArray();
        for (int k = 0; k < a.length(); k++) if (a.optJSONObject(k).optInt("id") != id) o.put(a.opt(k));
        Store.save(c, "rems", o);
    }
}
