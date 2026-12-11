package com.orbnote.app;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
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

    static final String ACTION_PIN = "pin", ACTION_SEND = "send", ACTION_EDIT = "edit", ACTION_MIC = "mic";
    static final String ACTION_PINNED = "com.orbnote.app.POSTIT_PINNED";

    /** Le texte d'un post-it de l'appli « mis sur l'écran » va au widget qui vient d'être posé. */
    static void takePending(Context ctx, int id) {
        SharedPreferences p = prefs(ctx);
        String t = p.getString("pendingPin", null);
        if (t == null) return;
        p.edit().remove("pendingPin").remove("pendingAt").putBoolean("parked_" + id, false).apply();
        save(ctx, id, t);
    }

    /** Pose sur l'écran d'accueil un post-it avec ce texte (il quitte l'appli). */
    static boolean pinWithText(Context ctx, String text) {
        if (android.os.Build.VERSION.SDK_INT < 26) return false;
        AppWidgetManager mgr = ctx.getSystemService(AppWidgetManager.class);
        if (mgr == null || !mgr.isRequestPinAppWidgetSupported()) return false;
        prefs(ctx).edit().putString("pendingPin", text == null ? "" : text).putLong("pendingAt", System.currentTimeMillis()).apply();
        Intent cb = new Intent(ctx, PostitWidget.class).setAction(ACTION_PINNED);
        int fl = PendingIntent.FLAG_UPDATE_CURRENT | (android.os.Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
        return mgr.requestPinAppWidget(new ComponentName(ctx, PostitWidget.class), null, PendingIntent.getBroadcast(ctx, 7, cb, fl));
    }

    @Override
    public void onUpdate(Context ctx, AppWidgetManager mgr, int[] ids) {
        // post-it de l'appli posé sur l'écran : si le téléphone n'a pas rappelé l'appli, le texte va au nouveau widget vide
        SharedPreferences p = prefs(ctx);
        String pend = p.getString("pendingPin", null);
        if (pend != null && System.currentTimeMillis() - p.getLong("pendingAt", 0) < 120000) {
            for (int id : ids) if (get(ctx, id).trim().isEmpty() && !parked(ctx, id)) { takePending(ctx, id); break; }
        }
        for (int id : ids) mgr.updateAppWidget(id, views(ctx, id));
    }

    @Override
    public void onDeleted(Context ctx, int[] ids) {
        SharedPreferences.Editor e = prefs(ctx).edit();
        for (int id : ids) {
            if (id == prefs(ctx).getInt("main", -1)) e.remove("main");
            else e.remove(KEY + "_" + id);
            e.remove("parked_" + id);
        }
        e.apply();
    }

    @Override
    public void onReceive(Context ctx, Intent intent) {
        if (ACTION_PINNED.equals(intent.getAction())) {
            int id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, -1);
            if (id >= 0) takePending(ctx, id);
            return;
        }
        if (ACTION_MODE.equals(intent.getAction())) {
            int id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, -1);
            String t = get(ctx, id);
            save(ctx, id, isList(t) ? toText(t) : toList(t));
            return;
        }
        super.onReceive(ctx, intent);
    }

    static SharedPreferences prefs(Context ctx) { return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }

    /** Le premier post-it posé est « le » post-it de l'appli (même texte que dans l'appli) ; les suivants ont chacun le leur. */
    static boolean isMain(Context ctx, int id) {
        if (id < 0) return true;
        SharedPreferences p = prefs(ctx);
        int m = p.getInt("main", -1);
        if (m == id) return true;
        if (m != -1) {
            int[] ids = AppWidgetManager.getInstance(ctx).getAppWidgetIds(new ComponentName(ctx, PostitWidget.class));
            boolean alive = false;
            if (ids != null) for (int x : ids) if (x == m) alive = true;
            if (alive) return false;
        }
        p.edit().putInt("main", id).apply();
        return true;
    }
    static String key(Context ctx, int id) { return isMain(ctx, id) ? KEY : KEY + "_" + id; }

    static String get(Context ctx) { return get(ctx, -1); }
    static String get(Context ctx, int id) {
        String t = prefs(ctx).getString(key(ctx, id), "");
        return t == null ? "" : t;
    }
    /** Post-it en cours d'écriture : celui de l'écran est masqué, pour que rien ne dépasse sous la fenêtre d'écriture. */
    static void setEditing(Context ctx, int id, boolean on) {
        if (id < 0) return;
        prefs(ctx).edit().putBoolean("editing_" + id, on).apply();
        AppWidgetManager.getInstance(ctx).updateAppWidget(id, views(ctx, id));
    }
    static boolean parked(Context ctx, int id) { return id >= 0 && prefs(ctx).getBoolean("parked_" + id, false); }
    static void setParked(Context ctx, int id, boolean on) {
        if (id < 0) return;
        prefs(ctx).edit().putBoolean("parked_" + id, on).apply();
        AppWidgetManager.getInstance(ctx).updateAppWidget(id, views(ctx, id));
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

    static PendingIntent act(Context ctx, int id, String action, int k) {
        Intent i = new Intent(ctx, PostitEditActivity.class).setAction(action);
        i.setData(android.net.Uri.parse("orbpostit://" + action + "/" + id));
        i.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id);
        i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        return PendingIntent.getActivity(ctx, id * 8 + k, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static RemoteViews views(Context ctx, int id) {
        if (id >= 0 && prefs(ctx).getBoolean("editing_" + id, false)) {
            RemoteViews e = new RemoteViews(ctx.getPackageName(), R.layout.postit_blank);
            e.setOnClickPendingIntent(R.id.postit_unpark, act(ctx, id, ACTION_EDIT, 0));
            return e;
        }
        if (parked(ctx, id)) {
            // envoyé dans l'appli : réduit à une ligne « ✓ [icône de l'appli] début du texte » ; le toucher le rouvre en entier
            RemoteViews p = new RemoteViews(ctx.getPackageName(), R.layout.postit_parked);
            String l = toText(get(ctx, id)).trim();
            int nl = l.indexOf('\n');
            p.setTextViewText(R.id.postit_sent_text, nl > 0 ? l.substring(0, nl) : l);
            PendingIntent pe = act(ctx, id, ACTION_EDIT, 0);
            p.setOnClickPendingIntent(R.id.postit_unpark, pe);
            p.setOnClickPendingIntent(R.id.postit_sent, pe);
            return p;
        }
        String t = get(ctx, id);
        boolean list = isList(t);
        RemoteViews v = new RemoteViews(ctx.getPackageName(), R.layout.postit_widget);
        v.setTextViewText(R.id.postit_text, t.trim().isEmpty() ? "Touchez pour écrire…" : display(t));
        v.setTextViewText(R.id.postit_mode, (list ? DONE : BOX) + " Courses");
        v.setInt(R.id.postit_mode, "setBackgroundResource", list ? R.drawable.chip_on : R.drawable.chip_bg);
        v.setTextColor(R.id.postit_mode, list ? Color.parseColor("#FFF6C2") : Color.parseColor("#3A3000"));

        // toucher le post-it = écrire directement dessus
        PendingIntent pe = act(ctx, id, ACTION_EDIT, 0);
        v.setOnClickPendingIntent(R.id.postit_text, pe);
        v.setOnClickPendingIntent(R.id.postit_title, pe);
        v.setOnClickPendingIntent(R.id.postit_root, pe);

        // « Courses » : bascule liste à cocher / texte, sans rien ouvrir
        Intent mode = new Intent(ctx, PostitWidget.class).setAction(ACTION_MODE);
        mode.setData(android.net.Uri.parse("orbpostit://mode/" + id));
        mode.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id);
        v.setOnClickPendingIntent(R.id.postit_mode, PendingIntent.getBroadcast(ctx, id * 8 + 1, mode, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));

        // « Envoyer dans l'appli ➜ » et « + » (nouveau post-it sur l'écran)
        // envoi : une copie part dans l'appli, le post-it de l'écran se réduit à une ligne « envoyé »
        v.setOnClickPendingIntent(R.id.postit_send, act(ctx, id, ACTION_SEND, 2));
        v.setOnClickPendingIntent(R.id.postit_add, act(ctx, id, ACTION_PIN, 3));
        v.setOnClickPendingIntent(R.id.postit_mic, act(ctx, id, ACTION_MIC, 5));

        // partager
        v.setOnClickPendingIntent(R.id.postit_share, PendingIntent.getActivity(ctx, id * 8 + 4, shareIntent(t), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        return v;
    }

    /** Ouvre l'appli qui range ce texte en post-it (à l'accueil, parmi les classeurs). */
    static Intent toApp(Context ctx, String text) {
        Intent i = new Intent(ctx, MainActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        i.putExtra("postitToApp", true);
        i.putExtra("postitText", text);
        return i;
    }

    /** Envoi dans l'appli : le texte est copié (pour l'appli) et le post-it de l'écran se réduit à une ligne « ✓ envoyé ». */
    static String takeForApp(Context ctx, int id) {
        String t = get(ctx, id);
        if (toText(t).trim().isEmpty()) return null;
        setParked(ctx, id, true);
        return t;
    }

    static Intent shareIntent(String t) {
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_TEXT, t);
        Intent c = Intent.createChooser(send, "Partager le post-it");
        c.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return c;
    }

    /** Post-it de l'appli (le principal) : enregistre et met à jour l'écran. */
    static void save(Context ctx, String text) {
        String old = get(ctx);
        prefs(ctx).edit().putString(KEY, text == null ? "" : text).apply();
        int m = prefs(ctx).getInt("main", -1);
        if (m >= 0) {
            // réouvert seulement si le texte change vraiment (l'appli renvoie le même texte après un envoi)
            if (text != null && !text.trim().isEmpty() && !text.equals(old)) prefs(ctx).edit().putBoolean("parked_" + m, false).apply();
            AppWidgetManager.getInstance(ctx).updateAppWidget(m, views(ctx, m));
        } else refreshAll(ctx);
    }

    /** Un post-it de l'écran : enregistre son texte et le redessine. */
    static void save(Context ctx, int id, String text) {
        if (id < 0) { save(ctx, text); return; }
        prefs(ctx).edit().putString(key(ctx, id), text == null ? "" : text).apply();
        AppWidgetManager.getInstance(ctx).updateAppWidget(id, views(ctx, id));
    }

    static void refreshAll(Context ctx) {
        AppWidgetManager mgr = AppWidgetManager.getInstance(ctx);
        int[] ids = mgr.getAppWidgetIds(new ComponentName(ctx, PostitWidget.class));
        if (ids != null) for (int id : ids) mgr.updateAppWidget(id, views(ctx, id));
    }

    /** Demande au lanceur de poser un post-it (Android 8+, si le lanceur le permet). */
    static boolean pin(Context ctx) {
        if (android.os.Build.VERSION.SDK_INT < 26) return false;
        AppWidgetManager mgr = ctx.getSystemService(AppWidgetManager.class);
        if (mgr == null || !mgr.isRequestPinAppWidgetSupported()) return false;
        return mgr.requestPinAppWidget(new ComponentName(ctx, PostitWidget.class), null, null);
    }
}
