package com.orbnote.app;

import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;

/**
 * Petite fenêtre de recherche, ouverte depuis une autre appli :
 * on sélectionne un mot (menu « Or Note To Be ») ou on partage un texte.
 * La page est transparente : l'autre appli reste visible derrière,
 * et seule la fenêtre de recherche (déplaçable) s'affiche par-dessus.
 */
public class FindActivity extends MainActivity {
    @Override
    protected boolean findMode() { return true; }

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        web.setBackgroundColor(Color.TRANSPARENT);
    }

    @Override
    protected String startUrl() {
        String t = textOf(getIntent());
        return URL + "?find=" + Uri.encode(t);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        web.loadUrl(URL + "?find=" + Uri.encode(textOf(intent)));
    }

    static String textOf(Intent i) {
        if (i == null) return "";
        CharSequence c = i.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT);
        if (c == null) c = i.getCharSequenceExtra(Intent.EXTRA_TEXT);
        String t = c == null ? "" : c.toString().trim().replaceAll("\\s+", " ");
        return t.length() > 80 ? t.substring(0, 80) : t;
    }
}
