package com.orbnote.app;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.StrikethroughSpan;
import android.widget.RemoteViews;

import java.text.Normalizer;
import java.util.regex.Pattern;

/**
 * Post-it jaune sur l'écran d'accueil du téléphone.
 * Toucher le texte = écrire directement dessus (PostitEditActivity se pose exactement par-dessus).
 * « Courses » = transforme le post-it en liste à cocher (☐ / ☑), et inversement.
 * Icône de partage = menu de partage du téléphone. Cloche au bout des lignes qui contiennent une date.
 */
public class PostitWidget extends AppWidgetProvider {
    static final String PREFS = "orb_postit";
    static final String KEY = "text";
    static final String ACTION_MODE = "com.orbnote.app.POSTIT_MODE";
    static final char BOX = '☐', DONE = '☑';

    @Override
    public void onUpdate(Context ctx, AppWidgetManager mgr, int[] ids) {
        for (int id : ids) mgr.updateAppWidget(id, views(ctx));
    }

    @Override
    public void onReceive(Context ctx, Intent intent) {
        if (ACTION_MODE.equals(intent.getAction())) {
            String t = get(ctx);
            save(ctx, isList(t) ? toText(t) : toList(t));
            return;
        }
        super.onReceive(ctx, intent);
    }

    static String get(Context ctx) {
        String t = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "");
        return t == null ? "" : t;
    }

    /* ---------- liste de courses ---------- */
    static boolean isItem(String l) { return l.length() > 0 && (l.charAt(0) == BOX || l.charAt(0) == DONE); }
    static boolean isList(String t) { for (String l : t.split("\n", -1)) if (isItem(l)) return true; return false; }
    static String strip(String l) { return isItem(l) ? l.substring(1).replaceFirst("^ ", "") : l; }
    static String toList(String t) {
        StringBuilder b = new StringBuilder();
        String[] ls = t.split("\n", -1);
        for (int i = 0; i < ls.length; i++) {
            String l = ls[i];
            if (i > 0) b.append('\n');
            b.append(l.trim().isEmpty() || isItem(l) ? l : BOX + " " + l);
        }
        if (t.trim().isEmpty()) return BOX + " ";
        return b.toString();
    }
    static String toText(String t) {
        StringBuilder b = new StringBuilder();
        String[] ls = t.split("\n", -1);
        for (int i = 0; i < ls.length; i++) { if (i > 0) b.append('\n'); b.append(strip(ls[i])); }
        return b.toString().trim().isEmpty() ? "" : b.toString();
    }

    /* ---------- date repérée dans une ligne (même idée que le Mémo) ---------- */
    private static final Pattern DATE = Pattern.compile(
        "(\\b\\d{1,2}(er)?\\s+(janv|jan|fevr|fev|mars|avr|mai|juin|juil|aout|sept|sep|oct|nov|dec)[a-z]*\\.?(?![a-z]))"
        + "|((^|[^\\d])\\d{1,2}[/.]\\d{1,2}([/.]\\d{2,4})?(?![\\d]))"
        + "|\\b(apres-demain|demain|aujourd ?hui|ce soir|ce matin|lundi|mardi|mercredi|jeudi|vendredi|samedi|dimanche|midi)\\b"
        + "|((^|[^\\d:])\\d{1,2}\\s*h\\s*(\\d{2})?(?![a-z\\d]))|(\\b\\d{1,2}:\\d{2}\\b)");
    static boolean hasDate(String line) {
        String t = Normalizer.normalize(line.toLowerCase(), Normalizer.Form.NFD).replaceAll("\\p{M}", "").replace('’', ' ').replace('\'', ' ');
        return DATE.matcher(t).find();
    }

    /** Texte affiché par le widget : cases, lignes cochées barrées, cloche au bout des lignes datées. */
    static CharSequence display(String t) {
        SpannableStringBuilder b = new SpannableStringBuilder();
        String[] ls = t.split("\n", -1);
        for (int i = 0; i < ls.length; i++) {
            String l = ls[i];
            if (i > 0) b.append('\n');
            int s = b.length();
            b.append(l);
            if (!l.isEmpty() && l.charAt(0) == DONE) {
                b.setSpan(new StrikethroughSpan(), s + 1, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                b.setSpan(new ForegroundColorSpan(Color.parseColor("#9A8A3A")), s, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            if (strip(l).trim().length() >= 3 && hasDate(l)) b.append("  🔔");
        }
        return b;
    }

    static RemoteViews views(Context ctx) {
        String t = get(ctx);
        boolean list = isList(t);
        RemoteViews v = new RemoteViews(ctx.getPackageName(), R.layout.postit_widget);
        v.setTextViewText(R.id.postit_text, t.trim().isEmpty() ? "Touchez pour écrire…" : display(t));
        v.setTextViewText(R.id.postit_mode, (list ? DONE : BOX) + " Courses");
        v.setInt(R.id.postit_mode, "setBackgroundResource", list ? R.drawable.chip_on : R.drawable.chip_bg);
        v.setTextColor(R.id.postit_mode, list ? Color.parseColor("#FFF6C2") : Color.parseColor("#3A3000"));

        // toucher le post-it = écrire directement dessus
        Intent edit = new Intent(ctx, PostitEditActivity.class);
        edit.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        PendingIntent pe = PendingIntent.getActivity(ctx, 7, edit, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        v.setOnClickPendingIntent(R.id.postit_text, pe);
        v.setOnClickPendingIntent(R.id.postit_title, pe);
        v.setOnClickPendingIntent(R.id.postit_root, pe);

        // « Courses » : bascule liste à cocher / texte, sans rien ouvrir
        Intent mode = new Intent(ctx, PostitWidget.class).setAction(ACTION_MODE);
        v.setOnClickPendingIntent(R.id.postit_mode, PendingIntent.getBroadcast(ctx, 9, mode, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));

        // flèche « Envoyer dans l'appli » : l'appli range le post-it en fiche (classeur « Post-it »)
        v.setOnClickPendingIntent(R.id.postit_send, PendingIntent.getActivity(ctx, 10, toApp(ctx), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));

        // partager
        v.setOnClickPendingIntent(R.id.postit_share, PendingIntent.getActivity(ctx, 8, shareIntent(t), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        return v;
    }

    static Intent toApp(Context ctx) {
        Intent i = new Intent(ctx, MainActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        i.putExtra("postitToApp", true);
        return i;
    }

    static Intent shareIntent(String t) {
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_TEXT, t);
        Intent c = Intent.createChooser(send, "Partager le post-it");
        c.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return c;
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
