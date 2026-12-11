package com.orbnote.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import java.util.HashSet;
import java.util.Set;

/** Post-it épinglé dans la barre de notification : notification fixe, la toucher ouvre le post-it dans l'appli. */
public class PostitNotif extends BroadcastReceiver {
    static final String CH = "postit_pin", TAG = "postit:", GONE = "gone";

    static NotificationManager nm(Context c) { return (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE); }
    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("orb_postit_notif", Context.MODE_PRIVATE); }

    static boolean allowed(Context c) {
        if (Build.VERSION.SDK_INT >= 33 && c.checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED) return false;
        NotificationManager m = nm(c);
        return m == null || Build.VERSION.SDK_INT < 24 || m.areNotificationsEnabled();
    }

    static void show(Context c, String id, String text) {
        NotificationManager m = nm(c);
        if (m == null || id == null) return;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CH, "Post-it épinglés", NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            m.createNotificationChannel(ch);
        }
        String t = PostitWidget.toText(text == null ? "" : text).trim();
        int nl = t.indexOf('\n');
        String title = nl > 0 ? t.substring(0, nl) : t, rest = nl > 0 ? t.substring(nl + 1) : "";
        CharSequence shown = PostitWidget.display(text == null ? "" : text);

        Intent open = new Intent(c, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        open.putExtra("openNote", id);
        open.setData(android.net.Uri.parse("orbnotif://open/" + id));
        PendingIntent pi = PendingIntent.getActivity(c, id.hashCode(), open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent gone = new Intent(c, PostitNotif.class).setAction("gone").putExtra("id", id);
        gone.setData(android.net.Uri.parse("orbnotif://gone/" + id));
        PendingIntent pg = PendingIntent.getBroadcast(c, id.hashCode(), gone, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(c, CH) : new Notification.Builder(c);
        b.setSmallIcon(R.drawable.ic_notif_pin)
            .setColor(0xFFE0B400)
            .setContentTitle(title.isEmpty() ? "Post-it" : title)
            .setContentText(rest)
            .setStyle(new Notification.BigTextStyle().bigText(shown))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setContentIntent(pi)
            .setDeleteIntent(pg);
        if (Build.VERSION.SDK_INT < 26) b.setPriority(Notification.PRIORITY_LOW);
        m.notify(TAG + id, 1, b.build());
    }

    static void hide(Context c, String id) {
        NotificationManager m = nm(c);
        if (m != null && id != null) m.cancel(TAG + id, 1);
    }

    /** Post-it retirés de la barre d'un geste (Android 14+) : l'appli les note comme « plus épinglés ». */
    static String takeGone(Context c) {
        Set<String> s = prefs(c).getStringSet(GONE, new HashSet<>());
        prefs(c).edit().remove(GONE).apply();
        org.json.JSONArray a = new org.json.JSONArray();
        for (String x : s) a.put(x);
        return a.toString();
    }

    @Override
    public void onReceive(Context c, Intent i) {
        String id = i.getStringExtra("id");
        if (id == null) return;
        Set<String> s = new HashSet<>(prefs(c).getStringSet(GONE, new HashSet<>()));
        s.add(id);
        prefs(c).edit().putStringSet(GONE, s).apply();
    }
}
