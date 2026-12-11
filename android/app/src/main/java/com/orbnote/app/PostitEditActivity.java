package com.orbnote.app;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Rect;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.TextView;

/**
 * Écrire directement sur le post-it de l'écran d'accueil : une fenêtre transparente, sans cadre,
 * dessine le même post-it exactement à la place et à la taille du widget, clavier ouvert, curseur à la fin.
 * Enregistré à chaque lettre ; toucher à côté ou « retour » referme et laisse le post-it à jour.
 */
public class PostitEditActivity extends Activity {
    private EditText ed;
    private TextView mode;
    private View card, root;
    private boolean busy;
    private int wid = -1;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Intent in = getIntent();
        wid = in.getIntExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID, -1);
        // « + » : poser un nouveau post-it sur l'écran (il faut une fenêtre au premier plan pour le demander)
        if (PostitWidget.ACTION_PIN.equals(in.getAction())) {
            boolean ok = false;
            try { ok = PostitWidget.pin(this); } catch (Exception ignored) { }
            if (!ok) android.widget.Toast.makeText(this, "Appui long sur l'écran › Widgets › Or Note To Be › Post-it", android.widget.Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        // « Envoyer dans l'appli ➜ » depuis le post-it de l'écran
        if (PostitWidget.ACTION_SEND.equals(in.getAction())) { send(PostitWidget.get(this, wid)); return; }
        PostitWidget.setParked(this, wid, false);
        PostitWidget.setEditing(this, wid, true);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        setContentView(R.layout.postit_edit);
        root = findViewById(R.id.edit_root);
        card = findViewById(R.id.edit_card);
        ed = findViewById(R.id.postit_edit);
        mode = findViewById(R.id.postit_mode);

        ed.setText(PostitWidget.get(this, wid));
        ed.setSelection(ed.length());
        drawMode();

        // place le post-it exactement sur le widget
        root.addOnLayoutChangeListener((v, l, t, r, bt, ol, ot, or, ob) -> place());
        root.setOnClickListener(v -> close());
        card.setOnClickListener(v -> { });

        mode.setOnClickListener(v -> {
            String s = ed.getText().toString();
            busy = true;
            ed.setText(PostitWidget.isList(s) ? PostitWidget.toText(s) : PostitWidget.toList(s));
            ed.setSelection(ed.length());
            busy = false;
            drawMode();
            PostitWidget.save(this, wid, ed.getText().toString());
        });
        findViewById(R.id.postit_share).setOnClickListener(v -> {
            PostitWidget.save(this, wid, ed.getText().toString());
            startActivity(PostitWidget.shareIntent(ed.getText().toString()));
        });

        findViewById(R.id.postit_send).setOnClickListener(v -> {
            PostitWidget.save(this, wid, ed.getText().toString());
            send(ed.getText().toString());
        });
        findViewById(R.id.postit_add).setOnClickListener(v -> {
            PostitWidget.save(this, wid, ed.getText().toString());
            try { PostitWidget.pin(this); } catch (Exception ignored) { }
        });

        // cocher / décocher en touchant la case au début d'une ligne
        ed.setOnTouchListener((v, e) -> {
            if (e.getAction() != MotionEvent.ACTION_UP) return false;
            int off = ed.getOffsetForPosition(e.getX(), e.getY());
            String s = ed.getText().toString();
            if (off < 0 || off > s.length()) return false;
            int ls = s.lastIndexOf('\n', Math.max(0, off - 1));
            ls = (off == 0) ? 0 : ls + 1;
            if (ls < s.length() && PostitWidget.isItem(s.substring(ls)) && off - ls <= 2 && e.getX() < ed.getTotalPaddingLeft() + ed.getTextSize() * 2) {
                char c = s.charAt(ls) == PostitWidget.BOX ? PostitWidget.DONE : PostitWidget.BOX;
                busy = true;
                int sel = ed.getSelectionStart();
                ed.getText().replace(ls, ls + 1, String.valueOf(c));
                ed.setSelection(Math.min(sel, ed.length()));
                busy = false;
                PostitWidget.save(this, wid, ed.getText().toString());
                return true;
            }
            return false;
        });

        // en mode Courses, « Entrée » ajoute une nouvelle case
        ed.addTextChangedListener(new TextWatcher() {
            int at = -1;
            public void beforeTextChanged(CharSequence s, int st, int c, int a) { }
            public void onTextChanged(CharSequence s, int st, int before, int count) {
                at = (!busy && count == 1 && before == 0 && st < s.length() && s.charAt(st) == '\n') ? st : -1;
            }
            public void afterTextChanged(Editable s) {
                if (busy) return;
                if (at >= 0) {
                    String str = s.toString();
                    int ls = str.lastIndexOf('\n', at - 1) + 1;
                    String prev = str.substring(ls, at);
                    if (PostitWidget.isItem(prev)) {
                        busy = true;
                        if (PostitWidget.strip(prev).trim().isEmpty()) s.replace(ls, at + 1, "");   // case vide + Entrée = fin de la liste
                        else s.insert(at + 1, PostitWidget.BOX + " ");
                        busy = false;
                    }
                    at = -1;
                }
                PostitWidget.prefs(PostitEditActivity.this).edit().putString(PostitWidget.key(PostitEditActivity.this, wid), s.toString()).apply();
            }
        });

        ed.requestFocus();
        ed.postDelayed(() -> {
            InputMethodManager im = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (im != null) im.showSoftInput(ed, InputMethodManager.SHOW_IMPLICIT);
        }, 120);
    }

    private void drawMode() {
        boolean list = PostitWidget.isList(ed.getText().toString());
        mode.setText((list ? PostitWidget.DONE : PostitWidget.BOX) + " Courses");
        mode.setBackgroundResource(list ? R.drawable.chip_on : R.drawable.chip_bg);
        mode.setTextColor(list ? Color.parseColor("#FFF6C2") : Color.parseColor("#3A3000"));
    }

    private void place() {
        Rect src = getIntent().getSourceBounds();
        int[] loc = new int[2];
        root.getLocationOnScreen(loc);
        int W = root.getWidth(), H = root.getHeight();
        if (W == 0 || H == 0) return;
        float dp = getResources().getDisplayMetrics().density;
        int w, h, x, y;
        if (src != null && src.width() > 0) {
            w = src.width(); h = src.height(); x = src.left - loc[0]; y = src.top - loc[1];
        } else {
            w = Math.min(W - (int) (32 * dp), (int) (320 * dp)); h = (int) (260 * dp); x = (W - w) / 2; y = (int) (80 * dp);
        }
        h = Math.max(h, (int) (150 * dp));
        if (y + h > H) y = Math.max(0, H - h);   // le clavier ne doit pas cacher le post-it
        FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) card.getLayoutParams();
        if (p.width == w && p.height == h && p.leftMargin == x && p.topMargin == y) return;
        p.width = w; p.height = h; p.leftMargin = x; p.topMargin = y;
        card.setLayoutParams(p);
    }

    private void close() { finish(); }

    private boolean sent;

    /** Envoie une copie du post-it dans l'appli ; celui de l'écran se réduit à une ligne « ✓ [icône] texte ». */
    private void send(String text) {
        String t = text == null ? "" : text;
        if (PostitWidget.toText(t).trim().isEmpty()) {
            android.widget.Toast.makeText(this, "Le post-it est vide", android.widget.Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        sent = true;
        PostitWidget.save(this, wid, t);
        PostitWidget.setParked(this, wid, true);
        Intent go = PostitWidget.toApp(this, t);
        go.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
        startActivity(go);
        overridePendingTransition(0, 0);
        finish();
    }

    @Override
    protected void onNewIntent(Intent i) { super.onNewIntent(i); setIntent(i); if (card != null) place(); }

    @Override
    protected void onPause() {
        super.onPause();
        if (ed == null) return;
        if (isFinishing()) PostitWidget.setEditing(this, wid, false);
        String s = ed.getText().toString();
        if (sent) return;
        PostitWidget.save(this, wid, s.trim().equals(String.valueOf(PostitWidget.BOX)) ? "" : s);
        if (isFinishing()) overridePendingTransition(0, 0);
    }

    @Override
    protected void onStop() { super.onStop(); if (!isChangingConfigurations()) finish(); }

    @Override
    protected void onDestroy() { super.onDestroy(); if (ed != null) PostitWidget.setEditing(this, wid, false); }
}
