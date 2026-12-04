package com.orbnote.app;

/**
 * La fenêtre de recherche ouverte depuis la bulle Android (comme une conversation Messages).
 * Elle reste disponible par-dessus les autres applis.
 */
public class BubbleActivity extends MainActivity {
    @Override
    protected boolean findMode() { return true; }

    @Override
    protected boolean bubbleMode() { return true; }

    @Override
    protected String startUrl() { return URL + "?find=&bubble=1"; }
}
