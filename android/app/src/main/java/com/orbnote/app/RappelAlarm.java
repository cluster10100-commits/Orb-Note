package com.orbnote.app;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.RingtoneManager;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

/** Rappels du Mémo programmés dans le téléphone : ils sonnent même quand l'appli est fermée (et après un redémarrage). */
public class RappelAlarm extends BroadcastReceiver {
    static final String CH = "rappels", KEY = "list", FIRE = "com.orbnote.app.RAPPEL";

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("orb_rappels", Context.MODE_PRIVATE); }

    static PendingIntent pi(Context c, String id, String t) {
        Intent i = new Intent(c, RappelAlarm.class).setAction(FIRE).putExtra("id", id).putExtra("t", t);
        i.setData(android.net.Uri.parse("orbrappel://" + id));
        return PendingIntent.getBroadcast(c, id.hashCode(), i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static void arm(Context c, String id, long at, String t) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        PendingIntent p = pi(c, id, t);
        if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p);
        else if (Build.VERSION.SDK_INT >= 23) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p);
        else am.setExact(AlarmManager.RTC_WAKEUP, at, p);
    }

    /** Remplace la liste des rappels à venir : annule ceux qui ont disparu, programme les autres. */
    static void sync(Context c, String json) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        try {
            JSONArray old = new JSONArray(prefs(c).getString(KEY, "[]"));
            for (int i = 0; i < old.length(); i++) {
                JSONObject o = old.getJSONObject(i);
                if (am != null) am.cancel(pi(c, o.getString("id"), o.optString("t")));
            }
            JSONArray now = new JSONArray(json == null ? "[]" : json);
            long t0 = System.currentTimeMillis();
            JSONArray keep = new JSONArray();
            for (int i = 0; i < now.length(); i++) {
                JSONObject o = now.getJSONObject(i);
                String id = o.getString("id");
                long at = o.getLong("at");
                if (!id.matches("[A-Za-z0-9_-]{1,64}") || at <= t0) continue;
                arm(c, id, at, o.optString("t"));
                keep.put(o);
            }
            prefs(c).edit().putString(KEY, keep.toString()).apply();
        } catch (Exception ignored) { }
    }

    /** Après un redémarrage du téléphone ou une mise à jour de l'appli : tout est reprogrammé. */
    static void rearm(Context c) { sync(c, prefs(c).getString(KEY, "[]")); }

    static void ring(Context c, String id, String t) {
        NotificationManager m = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (m == null) return;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CH, "Rappels", NotificationManager.IMPORTANCE_HIGH);
            ch.enableVibration(true);
            ch.setVibrationPattern(new long[]{0, 250, 150, 250});
            ch.setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
                new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).build());
            m.createNotificationChannel(ch);
        }
        Intent open = new Intent(c, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent po = PendingIntent.getActivity(c, ("r" + id).hashCode(), open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(c, CH) : new Notification.Builder(c);
        b.setSmallIcon(R.drawable.ic_notif_bell)
            .setColor(0xFFE8A317)
            .setContentTitle("⏰ Rappel")
            .setContentText(t)
            .setStyle(new Notification.BigTextStyle().bigText(t))
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_REMINDER)
            .setContentIntent(po);
        if (Build.VERSION.SDK_INT < 26) b.setPriority(Notification.PRIORITY_HIGH).setDefaults(Notification.DEFAULT_ALL);
        m.notify("rappel:" + id, 2, b.build());
    }

    @Override
    public void onReceive(Context c, Intent i) {
        String a = i.getAction();
        if (FIRE.equals(a)) {
            String id = i.getStringExtra("id"), t = i.getStringExtra("t");
            if (id == null) return;
            ring(c, id, t == null ? "" : t);
            // retiré de la liste : il a sonné
            try {
                JSONArray old = new JSONArray(prefs(c).getString(KEY, "[]")), keep = new JSONArray();
                for (int k = 0; k < old.length(); k++) if (!id.equals(old.getJSONObject(k).optString("id"))) keep.put(old.get(k));
                prefs(c).edit().putString(KEY, keep.toString()).apply();
            } catch (Exception ignored) { }
        } else if (Intent.ACTION_BOOT_COMPLETED.equals(a) || Intent.ACTION_MY_PACKAGE_REPLACED.equals(a)
            || "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED".equals(a)) {
            rearm(c);
        }
    }
}
