package com.orbnote.app;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;

/** Post-it jaune sur l'écran d'accueil du téléphone : affiche le texte écrit dans l'appli, un toucher ouvre l'appli. */
public class PostitWidget extends AppWidgetProvider {
    static final String PREFS = "orb_postit";
    static final String KEY = "text";

    @Override
    public void onUpdate(Context ctx, AppWidgetManager mgr, int[] ids) {
        for (int id : ids) mgr.updateAppWidget(id, views(ctx));
    }

    static RemoteViews views(Context ctx) {
        String t = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "");
        RemoteViews v = new RemoteViews(ctx.getPackageName(), R.layout.postit_widget);
        v.setTextViewText(R.id.postit_text, t == null || t.trim().isEmpty() ? "Post-it" : t);
        Intent open = new Intent(ctx, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        open.putExtra("postit", true);
        PendingIntent pi = PendingIntent.getActivity(ctx, 7, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        v.setOnClickPendingIntent(R.id.postit_text, pi);
        return v;
    }

    /** Enregistre le texte et met à jour tous les post-it posés sur l'écran d'accueil. */
    static void save(Context ctx, String text) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, text == null ? "" : text).apply();
        AppWidgetManager mgr = AppWidgetManager.getInstance(ctx);
        int[] ids = mgr.getAppWidgetIds(new ComponentName(ctx, PostitWidget.class));
        if (ids != null && ids.length > 0) {
            RemoteViews v = views(ctx);
            for (int id : ids) mgr.updateAppWidget(id, v);
        }
    }

    /** Demande au lanceur de poser un post-it (Android 8+, si le lanceur le permet). */
    static boolean pin(Context ctx) {
        if (android.os.Build.VERSION.SDK_INT < 26) return false;
        AppWidgetManager mgr = ctx.getSystemService(AppWidgetManager.class);
        if (mgr == null || !mgr.isRequestPinAppWidgetSupported()) return false;
        return mgr.requestPinAppWidget(new ComponentName(ctx, PostitWidget.class), null, null);
    }
}
