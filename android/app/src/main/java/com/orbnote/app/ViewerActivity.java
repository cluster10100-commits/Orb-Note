package com.orbnote.app;

/**
 * Or Note To Be ouvert depuis une autre appli (« Ouvrir avec », « Partager »).
 * C'est une fenêtre à part, posée au-dessus de l'appli d'origine (Mes fichiers…) :
 * la fermer ramène exactement là où on était, sans fermer l'explorateur.
 */
public class ViewerActivity extends MainActivity {
    @Override
    protected boolean viewerMode() { return true; }
}
