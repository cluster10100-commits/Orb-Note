package com.orbnote.app;

/**
 * La recherche seule, ouverte en petite fenêtre flottante (vue contextuelle Samsung,
 * fenêtre libre d'Android) par-dessus les autres applis.
 */
public class PopActivity extends MainActivity {
    @Override
    protected boolean findMode() { return true; }

    @Override
    protected String startUrl() { return URL + "?find=&pop=1"; }
}
