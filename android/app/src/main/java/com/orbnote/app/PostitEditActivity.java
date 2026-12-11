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
import android.widget.ImageView;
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
    private android.speech.SpeechRecognizer recog;
    private ImageView mic;
    private boolean listening;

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
        // 🎤 dictée : le texte entre là où est le curseur
        mic = findViewById(R.id.postit_mic);
        mic.setOnClickListener(v -> { if (listening) stopListen(); else listen(); });
        if (PostitWidget.ACTION_MIC.equals(in.getAction())) ed.postDelayed(this::listen, 350);   // 🎤 touché sur le widget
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

    static final int REQ_MIC = 21;

    private void listen() {
        if (isFinishing()) return;
        if (android.os.Build.VERSION.SDK_INT >= 23 && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, REQ_MIC);
            return;
        }
        if (!android.speech.SpeechRecognizer.isRecognitionAvailable(this)) { tell("Dictée indisponible sur ce téléphone"); return; }
        try {
            if (recog != null) recog.destroy();
            recog = android.speech.SpeechRecognizer.createSpeechRecognizer(this);
            recog.setRecognitionListener(new android.speech.RecognitionListener() {
                public void onResults(Bundle b) {
                    java.util.ArrayList<String> r = b == null ? null : b.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION);
                    drawMic(false);
                    if (r != null && !r.isEmpty()) put(r.get(0));
                }
                public void onError(int err) {
                    drawMic(false);
                    if (err == android.speech.SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) tell("Autorisez le micro pour Or Note To Be");
                    else if (err != android.speech.SpeechRecognizer.ERROR_NO_MATCH && err != android.speech.SpeechRecognizer.ERROR_SPEECH_TIMEOUT && err != android.speech.SpeechRecognizer.ERROR_CLIENT) tell("La dictée ne répond pas, réessayez");
                }
                public void onReadyForSpeech(Bundle b) { }
                public void onBeginningOfSpeech() { }
                public void onRmsChanged(float v) { }
                public void onBufferReceived(byte[] b) { }
                public void onEndOfSpeech() { }
                public void onPartialResults(Bundle b) { }
                public void onEvent(int t, Bundle b) { }
            });
            String lang = PostitWidget.prefs(this).getString("voiceLang", "fr-FR");
            Intent i = new Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            i.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            i.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, lang);
            i.putExtra(android.speech.RecognizerIntent.EXTRA_CALLING_PACKAGE, getPackageName());
            recog.startListening(i);
            drawMic(true);
            tell(lang.startsWith("en") ? "Speak…" : "Parlez…");
        } catch (Exception e) { drawMic(false); tell("Dictée indisponible"); }
    }

    private void stopListen() { try { if (recog != null) recog.stopListening(); } catch (Exception ignored) { } }

    private void drawMic(boolean on) {
        listening = on;
        if (mic == null) return;
        mic.setImageResource(on ? R.drawable.ic_mic_on : R.drawable.ic_mic);
        mic.setAlpha(on ? 1f : 0.75f);
    }

    private void tell(String m) { android.widget.Toast.makeText(this, m, android.widget.Toast.LENGTH_SHORT).show(); }

    /** met le texte dicté au curseur, avec une espace devant si besoin et une majuscule en début de phrase */
    private void put(String x) {
        x = x == null ? "" : x.trim();
        if (x.isEmpty() || ed == null) return;
        Editable s = ed.getText();
        int a = Math.max(0, Math.min(ed.getSelectionStart(), ed.getSelectionEnd())), b = Math.max(0, Math.max(ed.getSelectionStart(), ed.getSelectionEnd()));
        String all = s.toString();
        int ls = all.lastIndexOf('\n', a - 1) + 1, le = all.indexOf('\n', a);
        if (le < 0) le = all.length();
        String line = all.substring(ls, le);
        // liste de courses : chaque dictée en fin de ligne devient une nouvelle case
        if (a == b && a == le && PostitWidget.isList(all) && PostitWidget.isItem(line) && !PostitWidget.strip(line).trim().isEmpty()) {
            x = Character.toUpperCase(x.charAt(0)) + x.substring(1);
            String add = "\n" + PostitWidget.BOX + " " + x;
            busy = true;
            s.insert(a, add);
            busy = false;
            ed.setSelection(Math.min(a + add.length(), ed.length()));
            PostitWidget.save(this, wid, ed.getText().toString());
            return;
        }
        String pre = s.subSequence(0, a).toString();
        String sp = !pre.isEmpty() && !Character.isWhitespace(pre.charAt(pre.length() - 1)) ? " " : "";
        if (pre.trim().isEmpty() || pre.matches("(?s).*[.!?\\n]\\s*")) x = Character.toUpperCase(x.charAt(0)) + x.substring(1);
        String sa = b < s.length() && !Character.isWhitespace(s.charAt(b)) ? " " : "";
        s.replace(a, b, sp + x + sa);
        ed.setSelection(Math.min(a + sp.length() + x.length(), ed.length()));
        PostitWidget.save(this, wid, ed.getText().toString());
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        super.onRequestPermissionsResult(req, perms, res);
        if (req != REQ_MIC) return;
        if (res.length > 0 && res[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) listen();
        else tell("Autorisez le micro pour Or Note To Be");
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
    protected void onDestroy() {
        super.onDestroy();
        if (recog != null) { try { recog.destroy(); } catch (Exception ignored) { } recog = null; }
        if (ed != null) PostitWidget.setEditing(this, wid, false);
    }
}
