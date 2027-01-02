package com.orbnote.app;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.UriPermission;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Environment;
import android.provider.Settings;
import android.content.pm.PackageManager;
import java.text.Normalizer;
import android.os.ParcelFileDescriptor;
import android.os.Parcelable;
import android.print.PageRange;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintDocumentInfo;
import android.print.PrintManager;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import androidx.core.content.FileProvider;
import androidx.documentfile.provider.DocumentFile;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;

/**
 * Or Note To Be pour Android : ouvre l'appli web (mise à jour en ligne) et lui donne
 * les fonctions du téléphone : dossier d'enregistrement retenu, impression,
 * partage, ouverture des PDF reçus.
 */
public class MainActivity extends Activity {
    static final String URL = "https://cluster10100-commits.github.io/Orb-Note/";
    static final String HOST = "cluster10100-commits.github.io";
    static final int REQ_FILE = 1, REQ_FOLDER = 2, REQ_CAMERA = 3, REQ_VOICE = 4;
    String voiceId;
    android.speech.SpeechRecognizer recog;
    com.google.mlkit.vision.text.TextRecognizer ocrClient;
    String[] pendingVoice;
    String voiceLang = "fr-FR";

    WebView web;
    SharedPreferences prefs;
    ValueCallback<Uri[]> fileCb;
    Uri cameraUri;

    // Enregistrement en attente du choix du dossier
    String pendId, pendName, pendMime, pendPath = "", pendMovePath = "";
    byte[] pendData;
    String folderReqId;

    Uri incoming;
    final ArrayList<Uri> lastPicked = new ArrayList<>();
    String pendMoveId;
    boolean pageReady;

    /** Vrai pour la fenêtre ouverte depuis une autre appli. */
    protected boolean viewerMode() { return false; }

    /** Vrai pour la petite fenêtre de recherche ouverte depuis un texte sélectionné dans une autre appli. */
    protected boolean findMode() { return false; }

    /** Adresse chargée au démarrage. */
    protected String startUrl() { return URL; }

    /** Fiche à ouvrir, demandée depuis la fenêtre de recherche. */
    String pendingNote;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        prefs = getSharedPreferences("orb", MODE_PRIVATE);
        web = new WebView(this);
        setContentView(web);

        WebSettings st = web.getSettings();
        st.setJavaScriptEnabled(true);
        st.setDomStorageEnabled(true);
        st.setDatabaseEnabled(true);
        st.setAllowFileAccess(false);
        st.setTextZoom(100);
        st.setMediaPlaybackRequiresUserGesture(false);

        web.addJavascriptInterface(new Bridge(), "OrbAndroid");
        // Les pages sont dans l'appli. On garde exactement l'ancienne adresse du site, car Android range les fiches par adresse :
        // c'est ce qui permet de ne rien perdre. Le site, lui, n'est plus jamais contacté.
        final androidx.webkit.WebViewAssetLoader.AssetsPathHandler fichiers = new androidx.webkit.WebViewAssetLoader.AssetsPathHandler(getApplicationContext());
        final androidx.webkit.WebViewAssetLoader pages = new androidx.webkit.WebViewAssetLoader.Builder()
                .setDomain(HOST)
                .addPathHandler("/Orb-Note/", p -> fichiers.handle(p.isEmpty() ? "index.html" : p))
                .build();
        // La copie hors-ligne (sw.js) fait ses propres demandes : elles doivent aussi rester dans l'appli.
        android.webkit.ServiceWorkerController.getInstance().setServiceWorkerClient(new android.webkit.ServiceWorkerClient() {
            @Override
            public android.webkit.WebResourceResponse shouldInterceptRequest(WebResourceRequest req) {
                return pages.shouldInterceptRequest(req.getUrl());
            }
        });
        if ((getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0)
            WebView.setWebContentsDebuggingEnabled(true); // essais automatiques seulement
        web.setWebViewClient(new WebViewClient() {
            @Override
            public android.webkit.WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
                return pages.shouldInterceptRequest(req.getUrl());
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                Uri u = req.getUrl();
                String chemin = u.getPath();
                // Seules les pages de l'appli s'ouvrent ici ; tout autre lien part dans le navigateur ou l'appli de mail.
                if (HOST.equals(u.getHost()) && chemin != null && chemin.startsWith("/Orb-Note/")) return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception e) { toast("Aucune application pour ouvrir ce lien"); }
                return true;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                pageReady = true;
                deliverIncoming();
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView w, ValueCallback<Uri[]> cb, FileChooserParams p) {
                return openChooser(cb, p);
            }
        });

        handleIntent(getIntent());
        if (saved != null) web.restoreState(saved);
        else web.loadUrl(startUrl());
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (web != null) web.evaluateJavascript("window.orbResume&&window.orbResume()", null);
        // redessine le post-it de l'écran d'accueil (utile juste après une mise à jour de l'appli)
        try { PostitWidget.refreshAll(this); } catch (Exception ignored) { }
    }

    /* ---------- Synchro par le wifi de la maison, sans Internet ---------- */

    volatile LanServer lan;
    final android.os.Handler lanMinuteur = new android.os.Handler(android.os.Looper.getMainLooper());
    final Runnable lanFermer = () -> { if (lan != null) lan.fermer(); };

    @Override
    protected void onStart() {
        super.onStart();
        lanMinuteur.removeCallbacks(lanFermer); // la page rouvre la porte elle-même si besoin
    }

    @Override
    protected void onStop() {
        super.onStop();
        lanMinuteur.postDelayed(lanFermer, 120000); // laisse finir une synchro en cours
    }

    @Override
    protected void onDestroy() {
        lanMinuteur.removeCallbacks(lanFermer);
        lanFermer.run();
        super.onDestroy();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        web.saveState(out);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
        deliverIncoming();
    }

    @Override
    public void onBackPressed() {
        if (web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }

    /* ---------- PDF et photos reçus d'une autre appli ---------- */

    void handleIntent(Intent i) {
        if (i == null) return;
        String nid = i.getStringExtra("openNote");
        if (nid != null && nid.matches("[A-Za-z0-9_-]{1,64}")) pendingNote = nid;
        if (i.getBooleanExtra("postitToApp", false)) {
            int wid = i.getIntExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID, -1);
            String t = i.getStringExtra("postitText");
            if (t == null && wid >= 0) t = PostitWidget.takeForApp(this, wid);
            pendingPostit = t == null ? "" : t;
            i.removeExtra("postitToApp");
        }
        String a = i.getAction();
        if (Intent.ACTION_VIEW.equals(a) && i.getData() != null) incoming = i.getData();
        else if (Intent.ACTION_SEND.equals(a)) {
            Parcelable p = i.getParcelableExtra(Intent.EXTRA_STREAM);
            if (p instanceof Uri) incoming = (Uri) p;
        }
    }

    /** Post-it envoyé dans l'appli (flèche du widget) : la page le range en fiche */
    String pendingPostit;
    /** Post-it à épingler dès que la permission des notifications est donnée */
    String[] pendingNotif;
    boolean askedNotif;

    void deliverIncoming() {
        if (pageReady && pendingPostit != null) {
            final String t = pendingPostit; pendingPostit = null;
            web.evaluateJavascript("setTimeout(function(){window.orbPostitToApp&&window.orbPostitToApp(" + JSONObject.quote(t) + ")},500)", null);
        }
        if (pageReady && pendingNote != null) {
            final String n = pendingNote; pendingNote = null;
            web.evaluateJavascript("setTimeout(function(){window.orbOpenNote&&window.orbOpenNote(" + JSONObject.quote(n) + ")},400)", null);
        }
        if (!pageReady || incoming == null) return;
        final Uri u = incoming;
        incoming = null;
        new Thread(() -> {
            try {
                String name = displayName(u);
                String mime = getContentResolver().getType(u);
                if (mime == null) mime = name.toLowerCase().endsWith(".pdf") ? "application/pdf" : "";
                byte[] data = readAll(u);
                final String js = "window.orbIncoming&&window.orbIncoming(" + JSONObject.quote(name) + ","
                        + JSONObject.quote(mime) + ",'" + Base64.encodeToString(data, Base64.NO_WRAP) + "')";
                runOnUiThread(() -> web.evaluateJavascript(js, null));
            } catch (Exception e) {
                toast("Impossible d'ouvrir ce fichier");
            }
        }).start();
    }

    String displayName(Uri u) {
        String name = null;
        try (Cursor c = getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) name = c.getString(0);
        } catch (Exception e) { }
        if (name == null) name = u.getLastPathSegment();
        return name == null ? "document" : name;
    }

    byte[] readAll(Uri u) throws Exception {
        try (InputStream in = getContentResolver().openInputStream(u)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    /* ---------- Choix de fichiers et appareil photo ---------- */

    boolean openChooser(ValueCallback<Uri[]> cb, WebChromeClient.FileChooserParams p) {
        if (fileCb != null) fileCb.onReceiveValue(null);
        fileCb = cb;
        ArrayList<String> types = new ArrayList<>();
        boolean allImages = true;
        for (String t : p.getAcceptTypes()) {
            for (String s : t.split(",")) {
                s = s.trim();
                if (s.isEmpty()) continue;
                if (s.startsWith(".")) {
                    if (s.equals(".pdf")) s = "application/pdf";
                    else if (s.equals(".txt")) s = "text/plain";
                    else if (s.equals(".json")) s = "application/json";
                    else continue;
                }
                if (!types.contains(s)) types.add(s);
                if (!s.startsWith("image/")) allImages = false;
            }
        }
        try {
            if (p.isCaptureEnabled() && allImages && !types.isEmpty()) {
                File dir = new File(getCacheDir(), "camera");
                dir.mkdirs();
                File f = new File(dir, "photo_" + System.currentTimeMillis() + ".jpg");
                cameraUri = FileProvider.getUriForFile(this, getPackageName() + ".files", f);
                Intent i = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
                i.putExtra(MediaStore.EXTRA_OUTPUT, cameraUri);
                i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivityForResult(i, REQ_CAMERA);
                return true;
            }
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            if (types.size() == 1) i.setType(types.get(0));
            else {
                i.setType("*/*");
                if (!types.isEmpty()) i.putExtra(Intent.EXTRA_MIME_TYPES, types.toArray(new String[0]));
            }
            if (p.getMode() == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE)
                i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            startActivityForResult(i, REQ_FILE);
            return true;
        } catch (ActivityNotFoundException e) {
            fileCb = null;
            toast("Aucune appli ne peut ouvrir ce choix");
            return false;
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_VOICE) {
            String id = voiceId; voiceId = null;
            if (id == null) return;
            String txt = "";
            if (res == RESULT_OK && data != null) {
                ArrayList<String> r = data.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS);
                if (r != null && !r.isEmpty()) txt = r.get(0);
            }
            cb(id, txt.isEmpty() ? "cancel" : "ok", txt);
            return;
        }
        if (req == REQ_FILE) {
            Uri[] out = null;
            if (res == RESULT_OK && data != null) {
                ClipData cd = data.getClipData();
                if (cd != null && cd.getItemCount() > 0) {
                    out = new Uri[cd.getItemCount()];
                    for (int k = 0; k < out.length; k++) out[k] = cd.getItemAt(k).getUri();
                } else if (data.getData() != null) out = new Uri[]{data.getData()};
            }
            lastPicked.clear();
            if (out != null) for (Uri u : out) lastPicked.add(u);
            if (fileCb != null) fileCb.onReceiveValue(out);
            fileCb = null;
        } else if (req == REQ_CAMERA) {
            lastPicked.clear();
            if (fileCb != null) fileCb.onReceiveValue(res == RESULT_OK && cameraUri != null ? new Uri[]{cameraUri} : null);
            fileCb = null;
        } else if (req == REQ_FOLDER) {
            if (res == RESULT_OK && data != null && data.getData() != null) {
                Uri tree = data.getData();
                try {
                    getContentResolver().takePersistableUriPermission(tree,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                } catch (Exception e) { }
                DocumentFile d = DocumentFile.fromTreeUri(this, tree);
                String name = d != null && d.getName() != null ? d.getName() : "dossier choisi";
                prefs.edit().putString("folder", tree.toString()).putString("folderName", name).apply();
                if (folderReqId != null) { cb(folderReqId, "ok", name); folderReqId = null; }
                if (pendId != null) doPendingSave();
                if (pendMoveId != null) { final String mid = pendMoveId, mp = pendMovePath; pendMoveId = null; new Thread(() -> moveNow(mid, mp)).start(); }
            } else {
                if (folderReqId != null) { cb(folderReqId, "cancel", ""); folderReqId = null; }
                if (pendId != null) { cb(pendId, "cancel", ""); clearPending(); }
                if (pendMoveId != null) { cb(pendMoveId, "cancel", ""); pendMoveId = null; }
            }
        }
    }

    /* ---------- Dossier d'enregistrement retenu ---------- */

    Uri savedFolder() {
        String s = prefs.getString("folder", null);
        if (s == null) return null;
        Uri u = Uri.parse(s);
        for (UriPermission p : getContentResolver().getPersistedUriPermissions())
            if (p.getUri().equals(u) && p.isWritePermission()) return u;
        return null;
    }

    void openFolderPicker() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        String last = prefs.getString("folder", null);
        if (last != null && Build.VERSION.SDK_INT >= 26) {
            try {
                Uri tree = Uri.parse(last);
                Uri doc = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
                i.putExtra(DocumentsContract.EXTRA_INITIAL_URI, doc);
            } catch (Exception e) { }
        }
        try {
            toast("Choisissez le dossier où ranger les fichiers d'Or Note To Be");
            startActivityForResult(i, REQ_FOLDER);
        } catch (ActivityNotFoundException e) {
            if (folderReqId != null) { cb(folderReqId, "error", "choix de dossier indisponible"); folderReqId = null; }
            if (pendId != null) { cb(pendId, "error", "choix de dossier indisponible"); clearPending(); }
        }
    }

    void doPendingSave() {
        final String id = pendId, name = pendName, mime = pendMime;
        final byte[] data = pendData;
        clearPending();
        final String path = pendPath;
        new Thread(() -> writeToFolder(id, path, name, mime, data)).start();
    }

    void clearPending() { pendId = null; pendName = null; pendMime = null; pendData = null; pendPath = ""; }

    /** Ouvre (ou crée) Classeur/Onglet/Sous-dossier dans le dossier choisi. */
    DocumentFile subDir(Uri tree, String path) {
        DocumentFile dir = DocumentFile.fromTreeUri(this, tree);
        if (path == null) return dir;
        for (String seg : path.split("/")) {
            seg = safe(seg).trim();
            if (seg.isEmpty() || seg.equals("fichier")) continue;
            DocumentFile next = dir.findFile(seg);
            if (next == null || !next.isDirectory()) next = dir.createDirectory(seg);
            if (next == null) return dir;
            dir = next;
        }
        return dir;
    }

    void writeToFolder(String id, String path, String name, String mime, byte[] data) {
        Uri tree = savedFolder();
        if (tree == null) { cb(id, "error", "dossier inaccessible"); return; }
        try {
            DocumentFile dir = subDir(tree, path);
            DocumentFile f = dir.findFile(name);
            if (f == null) f = dir.createFile(mime == null || mime.isEmpty() ? "application/octet-stream" : mime, name);
            if (f == null) { cb(id, "error", "création du fichier impossible"); return; }
            try (OutputStream out = getContentResolver().openOutputStream(f.getUri(), "wt")) {
                out.write(data);
            }
            cb(id, "ok", prefs.getString("folderName", "dossier choisi"));
        } catch (Exception e) {
            cb(id, "error", String.valueOf(e.getMessage()));
        }
    }

    /* ---------- Déplacer les originaux dans le dossier Or Note To Be ---------- */

    void moveNow(String id, String path) {
        Uri tree = savedFolder();
        if (tree == null) { cb(id, "error", "dossier inaccessible"); return; }
        ArrayList<Uri> list = new ArrayList<>(lastPicked);
        lastPicked.clear();
        int moved = 0;
        DocumentFile dir = subDir(tree, path);
        for (Uri u : list) {
            try {
                String name = displayName(u);
                if (!name.startsWith("Or Note To Be - ")) name = "Or Note To Be - " + name;
                name = safe(name);
                String mime = getContentResolver().getType(u);
                byte[] data = readAll(u);
                DocumentFile f = dir.findFile(name);
                if (f == null) f = dir.createFile(mime == null ? "application/octet-stream" : mime, name);
                if (f == null) continue;
                try (OutputStream out = getContentResolver().openOutputStream(f.getUri(), "wt")) { out.write(data); }
                boolean gone = false;
                try { gone = DocumentsContract.deleteDocument(getContentResolver(), u); } catch (Exception e) { }
                if (gone) moved++;
            } catch (Exception e) { }
        }
        cb(id, "ok", moved + "/" + list.size());
    }

    /* ---------- Fouille du téléphone ---------- */

    static String normName(String s) {
        String n = Normalizer.normalize(s == null ? "" : s, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        return n.toLowerCase().replaceAll("[^a-z0-9]", "");
    }

    boolean allFiles() {
        if (Build.VERSION.SDK_INT >= 30) return Environment.isExternalStorageManager();
        return checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    String orbFolderPath() {
        try {
            Uri tree = savedFolder();
            if (tree == null) return null;
            String docId = DocumentsContract.getTreeDocumentId(tree);
            if (docId.startsWith("primary:"))
                return new File(Environment.getExternalStorageDirectory(), docId.substring(8)).getAbsolutePath();
        } catch (Exception e) { }
        return null;
    }

    static boolean wanted(String name) {
        String n = name.toLowerCase();
        return n.endsWith(".pdf") || n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png") || n.endsWith(".webp");
    }

    void walk(File dir, int depth, String skip, ArrayList<File> out) {
        if (depth > 9 || out.size() > 20000) return;
        File[] list = dir.listFiles();
        if (list == null) return;
        for (File f : list) {
            String n = f.getName();
            if (n.startsWith(".")) continue;
            if (f.isDirectory()) {
                if (depth == 0 && n.equals("Android")) continue;
                if (skip != null && f.getAbsolutePath().equals(skip)) continue;
                walk(f, depth + 1, skip, out);
            } else if (wanted(n)) out.add(f);
        }
    }

    JSONObject fileJson(File f, File root) throws Exception {
        JSONObject o = new JSONObject();
        o.put("path", f.getAbsolutePath());
        o.put("name", f.getName());
        String dir = f.getParentFile() == null ? "" : f.getParentFile().getAbsolutePath();
        String r = root.getAbsolutePath();
        o.put("dir", dir.startsWith(r) ? dir.substring(r.length()).replaceFirst("^/", "") : dir);
        o.put("size", f.length());
        o.put("mtime", f.lastModified());
        return o;
    }

    void scanNow(String id, String query) {
        try {
            File root = Environment.getExternalStorageDirectory();
            ArrayList<File> all = new ArrayList<>();
            walk(root, 0, orbFolderPath(), all);
            all.sort((a, b) -> Long.compare(b.lastModified(), a.lastModified()));
            ArrayList<String> terms = new ArrayList<>();
            for (String t : query.split("\\s*[,;]\\s*")) { String n = normName(t); if (n.length() >= 2) terms.add(n); }
            JSONArray matches = new JSONArray(), others = new JSONArray();
            for (File f : all) {
                String n = normName(f.getName());
                boolean hit = false;
                for (String t : terms) if (n.contains(t)) { hit = true; break; }
                if (hit) { if (matches.length() < 300) matches.put(fileJson(f, root)); }
                else if (f.getName().toLowerCase().endsWith(".pdf") && others.length() < 300) others.put(fileJson(f, root));
            }
            JSONObject res = new JSONObject();
            res.put("matches", matches);
            res.put("pdfs", others);
            res.put("total", all.size());
            cb(id, "ok", res.toString());
        } catch (Exception e) {
            cb(id, "error", String.valueOf(e.getMessage()));
        }
    }

    /* Fouille du dossier propre d'Or Note To Be (celui choisi pour les téléchargements) */
    void scanOrbNow(String id, String query) {
        try {
            String p = orbFolderPath();
            if (p == null) { cb(id, "nofolder", ""); return; }
            File root = new File(p);
            ArrayList<File> all = new ArrayList<>();
            walk(root, 1, null, all);
            all.sort((a, b) -> Long.compare(b.lastModified(), a.lastModified()));
            ArrayList<String> words = new ArrayList<>();
            for (String t : query.split("[\\s,;]+")) { String n = normName(t); if (n.length() >= 2) words.add(n); }
            JSONArray matches = new JSONArray();
            for (File f : all) {
                String n = normName(f.getName() + " " + (f.getParentFile() == null ? "" : f.getParentFile().getName()));
                boolean ok = !words.isEmpty();
                for (String w : words) if (!n.contains(w)) { ok = false; break; }
                if (ok && matches.length() < 200) matches.put(fileJson(f, root));
            }
            JSONObject res = new JSONObject();
            res.put("matches", matches);
            res.put("total", all.size());
            res.put("folder", root.getName());
            cb(id, "ok", res.toString());
        } catch (Exception e) { cb(id, "error", String.valueOf(e.getMessage())); }
    }

    /* ---------- Impression ---------- */

    void printPdfFile(String name, File f) {
        PrintManager pm = (PrintManager) getSystemService(PRINT_SERVICE);
        PrintDocumentAdapter a = new PrintDocumentAdapter() {
            @Override
            public void onLayout(PrintAttributes o, PrintAttributes n, CancellationSignal c, LayoutResultCallback cb, Bundle extras) {
                if (c.isCanceled()) { cb.onLayoutCancelled(); return; }
                cb.onLayoutFinished(new PrintDocumentInfo.Builder(name)
                        .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).build(), true);
            }

            @Override
            public void onWrite(PageRange[] pages, ParcelFileDescriptor dest, CancellationSignal c, WriteResultCallback cb) {
                try (InputStream in = new FileInputStream(f);
                     OutputStream out = new FileOutputStream(dest.getFileDescriptor())) {
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    cb.onWriteFinished(new PageRange[]{PageRange.ALL_PAGES});
                } catch (Exception e) {
                    cb.onWriteFailed(e.getMessage());
                }
            }
        };
        pm.print(name, a, new PrintAttributes.Builder().build());
    }

    /* ---------- Outils ---------- */

    /* ---------- Dictée avec un service vocal choisi (ex. Samsung) ---------- */
    void voiceStart(String id, String pkg, String cls, boolean offline) {
        try {
            if (recog != null) { try { recog.destroy(); } catch (Exception e) {} recog = null; }
            recog = "ondevice".equals(pkg) && Build.VERSION.SDK_INT >= 31 ? android.speech.SpeechRecognizer.createOnDeviceSpeechRecognizer(this) : android.speech.SpeechRecognizer.createSpeechRecognizer(this, new android.content.ComponentName(pkg, cls));
            final boolean[] done = {false};
            recog.setRecognitionListener(new android.speech.RecognitionListener() {
                public void onResults(Bundle b) {
                    if (done[0]) return; done[0] = true;
                    ArrayList<String> r = b == null ? null : b.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION);
                    String t = r != null && !r.isEmpty() ? r.get(0) : "";
                    cb(id, t.isEmpty() ? "cancel" : "ok", t);
                    try { recog.destroy(); } catch (Exception e) {} recog = null;
                }
                public void onError(int err) {
                    if (done[0]) return; done[0] = true;
                    if ("ondevice".equals(pkg) && (err == 12 || err == 13) && Build.VERSION.SDK_INT >= 33) {
                        try {
                            Intent d = new Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
                            d.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, voiceLang);
                            recog.triggerModelDownload(d);
                            cb(id, "download", "");
                        } catch (Exception e) { cb(id, "error", "code " + err); }
                        return;
                    }
                    cb(id, err == android.speech.SpeechRecognizer.ERROR_NO_MATCH || err == android.speech.SpeechRecognizer.ERROR_SPEECH_TIMEOUT ? "cancel" : "error", "code " + err);
                    try { recog.destroy(); } catch (Exception e) {} recog = null;
                }
                public void onReadyForSpeech(Bundle b) {}
                public void onBeginningOfSpeech() {}
                public void onRmsChanged(float v) {}
                public void onBufferReceived(byte[] b) {}
                public void onEndOfSpeech() {}
                public void onPartialResults(Bundle b) {}
                public void onEvent(int t, Bundle b) {}
            });
            Intent i = new Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            i.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            i.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, voiceLang);
            i.putExtra(android.speech.RecognizerIntent.EXTRA_CALLING_PACKAGE, getPackageName());
            if (offline) i.putExtra(android.speech.RecognizerIntent.EXTRA_PREFER_OFFLINE, true);
            recog.startListening(i);
        } catch (Exception e) { cb(id, "error", String.valueOf(e.getMessage())); }
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        super.onRequestPermissionsResult(req, perms, res);
        if (req == 12 && pendingNotif != null) {
            String[] p = pendingNotif; pendingNotif = null;
            if (res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED) PostitNotif.show(this, p[0], p[1]);
            else web.evaluateJavascript("window.orbNotifRefused&&window.orbNotifRefused(" + JSONObject.quote(p[0]) + ")", null);
        }
        if (req == 11 && pendingVoice != null) {
            String[] p = pendingVoice; pendingVoice = null;
            if (res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED) voiceStart(p[0], p[1], p[2], "1".equals(p[3]));
            else cb(p[0], "noperm", "");
        }
    }

    boolean hasPkg(String p) {
        try { getPackageManager().getPackageInfo(p, 0); return true; } catch (Exception e) { return false; }
    }

    void cb(String id, String status, String info) {
        final String js = "window.__orbCb&&window.__orbCb(" + JSONObject.quote(id) + "," + JSONObject.quote(status)
                + "," + JSONObject.quote(info == null ? "" : info) + ")";
        runOnUiThread(() -> web.evaluateJavascript(js, null));
    }

    static boolean appEn = false;
    static final java.util.Map<String,String> EN = new java.util.HashMap<>();
    static {
        EN.put("Aucune application pour ouvrir ce lien", "No app can open this link");
        EN.put("Impossible d'ouvrir ce fichier", "Can't open this file");
        EN.put("Téléchargement de la mise à jour impossible. Réessayez.", "The update could not be downloaded. Try again.");
        EN.put("Touchez Or-Note-To-Be.apk puis « Mettre à jour »", "Tap Or-Note-To-Be.apk then “Update”");
        EN.put("Ouvrez l'appli Mes fichiers › Téléchargements", "Open the Files app › Downloads");
        EN.put("Aucune appli ne peut ouvrir ce choix", "No app can open this choice");
        EN.put("Choisissez le dossier où ranger les fichiers d'Or Note To Be", "Choose the folder for Or Note To Be files");
        EN.put("Ouvrez Paramètres › Applis › Or Note To Be › Autorisations", "Open Settings › Apps › Or Note To Be › Permissions");
        EN.put("Impression impossible", "Can't print");
        EN.put("Ouvrez les Paramètres du téléphone", "Open the phone's Settings");
        EN.put("Empreinte ou code du téléphone", "Fingerprint or phone code");
    }
    /** Quand la mise à jour est téléchargée, ouvrir tout seul la liste des téléchargements :
     *  il ne reste qu'à toucher Or-Note-To-Be.apk puis « Mettre à jour ». */
    void watchDownload(android.app.DownloadManager dm, long dl) {
        android.content.BroadcastReceiver rc = new android.content.BroadcastReceiver() {
            @Override public void onReceive(android.content.Context c, Intent i) {
                long got = i.getLongExtra(android.app.DownloadManager.EXTRA_DOWNLOAD_ID, -1);
                if (got != dl) return;
                try { unregisterReceiver(this); } catch (Exception e) { }
                boolean ok = false;
                try (Cursor q = dm.query(new android.app.DownloadManager.Query().setFilterById(dl))) {
                    if (q != null && q.moveToFirst()) ok = q.getInt(q.getColumnIndexOrThrow(android.app.DownloadManager.COLUMN_STATUS)) == android.app.DownloadManager.STATUS_SUCCESSFUL;
                } catch (Exception e) { }
                if (!ok) { toast("Téléchargement de la mise à jour impossible. Réessayez."); return; }
                toast("Touchez Or-Note-To-Be.apk puis « Mettre à jour »");
                openDownloadsList();
            }
        };
        android.content.IntentFilter f = new android.content.IntentFilter(android.app.DownloadManager.ACTION_DOWNLOAD_COMPLETE);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(rc, f, android.content.Context.RECEIVER_EXPORTED);
        else registerReceiver(rc, f);
    }

    void openDownloadsList() {
        try { startActivity(new Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return; } catch (Exception e) { }
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("content://com.android.externalstorage.documents/document/primary%3ADownload")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); } catch (Exception e) { toast("Ouvrez l'appli Mes fichiers › Téléchargements"); }
    }


    static String tr(String s) { if (!appEn || s == null) return s; String e = EN.get(s); return e == null ? s : e; }
    void toast(String s) { runOnUiThread(() -> Toast.makeText(this, tr(s), Toast.LENGTH_LONG).show()); }

    static String safe(String n) {
        String s = n == null ? "fichier" : n.replaceAll("[\\\\/:*?\"<>|]+", " ").trim();
        return s.isEmpty() ? "fichier" : s;
    }

    /* ---------- Pont appelé par la page ---------- */

    class Bridge {
        @JavascriptInterface
        public boolean isApp() { return true; }

        @JavascriptInterface
        public boolean isViewer() { return viewerMode(); }

        /** Ouvre la porte wifi et renvoie {"ips":[…],"port":…} ; port 0 = impossible. */
        @JavascriptInterface
        public String lanStart() {
            try {
                synchronized (MainActivity.this) {
                    if (lan == null) lan = new LanServer((id, action, session, corps) -> {
                        final String js = "window.orbLan?orbLan(" + id + ",'" + action + "','" + session + "'," + JSONObject.quote(corps) + "):OrbAndroid.lanReply(" + id + ",503,'')";
                        runOnUiThread(() -> web.evaluateJavascript(js, null));
                    });
                }
                return new JSONObject().put("ips", new JSONArray(LanServer.adresses())).put("port", lan.ouvrir()).toString();
            } catch (Exception e) { return "{\"ips\":[],\"port\":0}"; }
        }

        @JavascriptInterface
        public void lanStop() { if (lan != null) lan.fermer(); }

        /** Réponse de la page à une demande arrivée par le wifi. */
        @JavascriptInterface
        public void lanReply(int id, int code, String corps) { if (lan != null) lan.repondre(id, code, corps); }

        /** Mise à jour : le gestionnaire de téléchargement d'Android récupère l'APK ; toucher la notification lance l'installation (analyse Play Protect comprise). */
        @JavascriptInterface
        public void dmUpdate(String id, String url) {
            try {
                File old = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Or-Note-To-Be.apk");
                try { if (old.exists()) old.delete(); } catch (Exception e) { }
                android.app.DownloadManager dm = (android.app.DownloadManager) getSystemService(DOWNLOAD_SERVICE);
                android.app.DownloadManager.Request r = new android.app.DownloadManager.Request(Uri.parse(url));
                r.setTitle("Or Note To Be");
                r.setDescription(appEn ? "New version · tap to install" : "Nouvelle version · touchez pour installer");
                r.setMimeType("application/vnd.android.package-archive");
                r.setNotificationVisibility(android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                r.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "Or-Note-To-Be.apk");
                final long dl = dm.enqueue(r);
                watchDownload(dm, dl);
                cb(id, "ok", "");
            } catch (Exception e) { cb(id, "error", String.valueOf(e.getMessage())); }
        }

        /** Ouvre la liste des téléchargements du téléphone (pour toucher Or-Note-To-Be.apk) */
        @JavascriptInterface
        public void openDownloads() { runOnUiThread(() -> openDownloadsList()); }

        /** Texte du presse-papiers, pour « Coller » sur une page */
        @JavascriptInterface
        public String clipText() {
            try {
                android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                if (cm == null || !cm.hasPrimaryClip() || cm.getPrimaryClip().getItemCount() == 0) return "";
                CharSequence t = cm.getPrimaryClip().getItemAt(0).coerceToText(MainActivity.this);
                return t == null ? "" : t.toString();
            } catch (Exception e) { return ""; }
        }

        /** Post-it : texte affiché par le widget de l'écran d'accueil */
        @JavascriptInterface
        public void setPostit(String text) { PostitWidget.save(MainActivity.this, text); }

        /** Post-it : texte actuel (il a pu être écrit directement sur l'écran d'accueil) */
        @JavascriptInterface
        public String getPostit() { return PostitWidget.get(MainActivity.this); }

        /** Post-it épinglé dans la barre de notification (affiche ou met à jour). Renvoie false si la permission est demandée. */
        @JavascriptInterface
        public boolean notifPin(String id, String text) {
            if (id == null || !id.matches("[A-Za-z0-9_-]{1,64}")) return false;
            if (!PostitNotif.allowed(MainActivity.this)) {
                if (Build.VERSION.SDK_INT >= 33) {
                    pendingNotif = new String[]{id, text};
                    runOnUiThread(() -> requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 12));
                    return false;
                }
                runOnUiThread(() -> { try { startActivity(new Intent("android.settings.APP_NOTIFICATION_SETTINGS").putExtra("android.provider.extra.APP_PACKAGE", getPackageName())); } catch (Exception ignored) { } });
                return false;
            }
            PostitNotif.show(MainActivity.this, id, text);
            return true;
        }

        @JavascriptInterface
        public void notifUnpin(String id) { PostitNotif.hide(MainActivity.this, id); }

        /** Rappels à venir (JSON [{id,at,t}]) : programmés dans le téléphone, ils sonnent même appli fermée */
        @JavascriptInterface
        public void alarmSync(String json) {
            RappelAlarm.sync(MainActivity.this, json);
            if (json != null && json.length() > 2 && !PostitNotif.allowed(MainActivity.this) && Build.VERSION.SDK_INT >= 33 && !askedNotif) {
                askedNotif = true;
                runOnUiThread(() -> requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 13));
            }
        }

        /** Post-it retirés de la barre d'un geste depuis la dernière fois (JSON) */
        @JavascriptInterface
        public String notifGone() { return PostitNotif.takeGone(MainActivity.this); }

        /** Post-it de l'appli : posé sur l'écran d'accueil avec son texte (il quitte l'appli) */
        @JavascriptInterface
        public boolean pinPostitText(String text) {
            try { return PostitWidget.pinWithText(MainActivity.this, text); } catch (Exception e) { return false; }
        }

        /** Post-it : demande au téléphone de le poser sur l'écran d'accueil */
        @JavascriptInterface
        public boolean pinPostit() {
            try { return PostitWidget.pin(MainActivity.this); } catch (Exception e) { return false; }
        }

        @JavascriptInterface
        public String appVersion() {
            try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
            catch (Exception e) { return "?"; }
        }

        @JavascriptInterface
        public void closeApp() { runOnUiThread(() -> { if (viewerMode() || findMode()) finish(); }); }

        @JavascriptInterface
        public boolean isFind() { return findMode(); }

        /** Depuis la fenêtre de recherche : ouvrir la fiche dans l'appli complète. */
        @JavascriptInterface
        public void openInApp(String noteId) {
            runOnUiThread(() -> {
                try {
                    Intent i = new Intent(MainActivity.this, MainActivity.class);
                    if (noteId != null && !noteId.isEmpty()) i.putExtra("openNote", noteId);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                    startActivity(i);
                    if (findMode()) finish();
                } catch (Exception e) { }
            });
        }

        @JavascriptInterface
        public String folderName() {
            return savedFolder() != null ? prefs.getString("folderName", "") : "";
        }

        @JavascriptInterface
        public void saveFile(String id, String name, String mime, String b64) { saveFileIn(id, "", name, mime, b64); }

        @JavascriptInterface
        public void saveFileIn(String id, String path, String name, String mime, String b64) {
            byte[] data;
            try { data = Base64.decode(b64, Base64.DEFAULT); }
            catch (Exception e) { cb(id, "error", "fichier illisible"); return; }
            if (savedFolder() != null) {
                writeToFolder(id, path, safe(name), mime, data);
                return;
            }
            runOnUiThread(() -> {
                if (pendId != null) cb(pendId, "cancel", "");
                pendId = id; pendName = safe(name); pendMime = mime; pendData = data; pendPath = path == null ? "" : path;
                openFolderPicker();
            });
        }

        @JavascriptInterface
        public boolean canMove() { return true; }

        @JavascriptInterface
        public boolean canScan() { return true; }

        @JavascriptInterface
        public boolean canDeleteCopies() { return true; }

        /** Efface une copie à un endroit précis du dossier, puis les dossiers devenus vides. */
        @JavascriptInterface
        public void deleteCopyAt(String id, String path, String name) {
            new Thread(() -> {
                try {
                    Uri tree = savedFolder();
                    if (tree == null) { cb(id, "ok", "0"); return; }
                    DocumentFile root = DocumentFile.fromTreeUri(MainActivity.this, tree);
                    ArrayList<DocumentFile> chain = new ArrayList<>();
                    DocumentFile dir = root;
                    if (path != null) for (String seg : path.split("/")) {
                        seg = safe(seg).trim();
                        if (seg.isEmpty() || seg.equals("fichier") || dir == null) continue;
                        DocumentFile next = dir.findFile(seg);
                        dir = next != null && next.isDirectory() ? next : null;
                        if (dir != null) chain.add(dir);
                    }
                    int n = 0;
                    if (dir != null) {
                        DocumentFile f = dir.findFile(safe(name));
                        if (f != null && f.isFile() && f.delete()) n++;
                        for (int k = chain.size() - 1; k >= 0; k--) {
                            DocumentFile d = chain.get(k);
                            if (d.listFiles().length == 0) d.delete(); else break;
                        }
                    }
                    cb(id, "ok", String.valueOf(n));
                } catch (Exception e) { cb(id, "error", String.valueOf(e.getMessage())); }
            }).start();
        }

        @JavascriptInterface
        public void deleteCopies(String id, String path, String name, String origPath) {
            new Thread(() -> {
                int n = 0;
                try {
                    Uri tree = savedFolder();
                    if (tree != null) {
                        String fname = safe(name);
                        DocumentFile root = DocumentFile.fromTreeUri(MainActivity.this, tree);
                        DocumentFile dir = root;
                        if (path != null) for (String seg : path.split("/")) {
                            seg = safe(seg).trim();
                            if (seg.isEmpty() || seg.equals("fichier") || dir == null) continue;
                            DocumentFile next = dir.findFile(seg);
                            dir = next != null && next.isDirectory() ? next : null;
                        }
                        if (dir != null) { DocumentFile f = dir.findFile(fname); if (f != null && f.delete()) n++; }
                        if (dir != root && root != null) { DocumentFile f = root.findFile(fname); if (f != null && f.isFile() && f.delete()) n++; }
                    }
                    if (origPath != null && !origPath.isEmpty() && allFiles()) {
                        File o = new File(origPath);
                        if (o.isFile() && o.delete()) n++;
                    }
                    cb(id, "ok", String.valueOf(n));
                } catch (Exception e) { cb(id, "error", String.valueOf(e.getMessage())); }
            }).start();
        }

        @JavascriptInterface
        public boolean hasAllFiles() { return allFiles(); }

        @JavascriptInterface
        public void askAllFiles() {
            runOnUiThread(() -> {
                try {
                    if (Build.VERSION.SDK_INT >= 30) {
                        try {
                            startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + getPackageName())));
                        } catch (Exception e) {
                            startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
                        }
                    } else {
                        requestPermissions(new String[]{android.Manifest.permission.READ_EXTERNAL_STORAGE,
                                android.Manifest.permission.WRITE_EXTERNAL_STORAGE}, 9);
                    }
                } catch (Exception e) { toast("Ouvrez Paramètres › Applis › Or Note To Be › Autorisations"); }
            });
        }

        @JavascriptInterface
        public void scanOrb(String id, String query) {
            if (!allFiles()) { cb(id, "noperm", ""); return; }
            new Thread(() -> scanOrbNow(id, query == null ? "" : query)).start();
        }

        @JavascriptInterface
        public void scan(String id, String query) {
            if (!allFiles()) { cb(id, "noperm", ""); return; }
            new Thread(() -> scanNow(id, query == null ? "" : query)).start();
        }

        /* Lire le texte d'une photo ou d'un scan (ML Kit, sur le téléphone, sans internet une fois le modèle installé) */
        @JavascriptInterface
        public boolean canOcr() { return true; }

        @JavascriptInterface
        public void ocr(String id, String b64) {
            new Thread(() -> {
                try {
                    byte[] d = Base64.decode(b64, Base64.DEFAULT);
                    android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
                    o.inJustDecodeBounds = true;
                    android.graphics.BitmapFactory.decodeByteArray(d, 0, d.length, o);
                    int sc = 1;
                    while (Math.max(o.outWidth, o.outHeight) / sc > 2600) sc *= 2;
                    android.graphics.BitmapFactory.Options o2 = new android.graphics.BitmapFactory.Options();
                    o2.inSampleSize = sc;
                    final android.graphics.Bitmap bm = android.graphics.BitmapFactory.decodeByteArray(d, 0, d.length, o2);
                    if (bm == null) { cb(id, "error", "image illisible"); return; }
                    synchronized (MainActivity.this) {
                        if (ocrClient == null) ocrClient = com.google.mlkit.vision.text.TextRecognition.getClient(com.google.mlkit.vision.text.latin.TextRecognizerOptions.DEFAULT_OPTIONS);
                    }
                    ocrClient.process(com.google.mlkit.vision.common.InputImage.fromBitmap(bm, 0))
                        .addOnSuccessListener(t -> { bm.recycle(); cb(id, "ok", t.getText()); })
                        .addOnFailureListener(e -> {
                            bm.recycle();
                            boolean wait = e instanceof com.google.mlkit.common.MlKitException && ((com.google.mlkit.common.MlKitException) e).getErrorCode() == com.google.mlkit.common.MlKitException.UNAVAILABLE;
                            cb(id, wait ? "wait" : "error", String.valueOf(e.getMessage()));
                        });
                } catch (Throwable e) { cb(id, "error", String.valueOf(e.getMessage())); }
            }).start();
        }

        @JavascriptInterface
        public void readPath(String id, String path) {
            new Thread(() -> {
                try {
                    File f = new File(path);
                    if (!f.isFile() || f.length() > 40L * 1024 * 1024) { cb(id, "error", "fichier trop gros ou introuvable"); return; }
                    byte[] data = readAll(Uri.fromFile(f));
                    cb(id, "ok", Base64.encodeToString(data, Base64.NO_WRAP));
                } catch (Exception e) { cb(id, "error", String.valueOf(e.getMessage())); }
            }).start();
        }

        @JavascriptInterface
        public boolean canDeletePath() { return true; }

        @JavascriptInterface
        public void deletePath(String id, String path) {
            new Thread(() -> {
                try {
                    if (!allFiles()) { cb(id, "noperm", ""); return; }
                    File f = new File(path);
                    String root = android.os.Environment.getExternalStorageDirectory().getCanonicalPath();
                    if (!f.isFile() || !f.getCanonicalPath().startsWith(root + "/")) { cb(id, "error", "fichier introuvable"); return; }
                    if (!f.delete()) { cb(id, "error", "suppression refusée"); return; }
                    try { android.media.MediaScannerConnection.scanFile(MainActivity.this, new String[]{path}, null, null); } catch (Exception ignored) {}
                    cb(id, "ok", "");
                } catch (Exception e) { cb(id, "error", String.valueOf(e.getMessage())); }
            }).start();
        }

        @JavascriptInterface
        public void fileToFolder(String id, String path, String destPath, boolean removeOriginal) {
            new Thread(() -> {
                try {
                    Uri tree = savedFolder();
                    if (tree == null) { cb(id, "nofolder", ""); return; }
                    File src = new File(path);
                    String name = src.getName();
                    if (!name.startsWith("Or Note To Be - ")) name = "Or Note To Be - " + name;
                    name = safe(name);
                    DocumentFile dir = subDir(tree, destPath);
                    DocumentFile f = dir.findFile(name);
                    String mime = name.toLowerCase().endsWith(".pdf") ? "application/pdf" : "image/*";
                    if (f == null) f = dir.createFile(mime.equals("image/*") ? "application/octet-stream" : mime, name);
                    if (f == null) { cb(id, "error", "création impossible"); return; }
                    try (InputStream in = new FileInputStream(src); OutputStream out = getContentResolver().openOutputStream(f.getUri(), "wt")) {
                        byte[] buf = new byte[65536];
                        int n;
                        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    }
                    boolean gone = removeOriginal && src.delete();
                    cb(id, "ok", gone ? "moved" : "copied");
                } catch (Exception e) { cb(id, "error", String.valueOf(e.getMessage())); }
            }).start();
        }

        @JavascriptInterface
        public void moveOriginals(String id) { moveOriginalsIn(id, ""); }

        @JavascriptInterface
        public void moveOriginalsIn(String id, String path) {
            if (lastPicked.isEmpty()) { cb(id, "ok", "0/0"); return; }
            if (savedFolder() != null) { moveNow(id, path); return; }
            runOnUiThread(() -> { pendMoveId = id; pendMovePath = path == null ? "" : path; openFolderPicker(); });
        }

        @JavascriptInterface
        public void chooseFolder(String id) {
            runOnUiThread(() -> { folderReqId = id; openFolderPicker(); });
        }

        @JavascriptInterface
        public void share(String id, String title, String text, String filesJson) {
            try {
                ArrayList<Uri> uris = new ArrayList<>();
                String type = null;
                JSONArray arr = new JSONArray(filesJson == null || filesJson.isEmpty() ? "[]" : filesJson);
                File dir = new File(getCacheDir(), "share");
                dir.mkdirs();
                for (int k = 0; k < arr.length(); k++) {
                    JSONObject o = arr.getJSONObject(k);
                    File f = new File(dir, safe(o.optString("name", "fichier")));
                    try (OutputStream out = new FileOutputStream(f)) {
                        out.write(Base64.decode(o.getString("data"), Base64.DEFAULT));
                    }
                    uris.add(FileProvider.getUriForFile(MainActivity.this, getPackageName() + ".files", f));
                    String t = o.optString("type", "application/octet-stream");
                    type = type == null ? t : (type.equals(t) ? type : "*/*");
                }
                Intent i;
                if (uris.isEmpty()) {
                    i = new Intent(Intent.ACTION_SEND);
                    i.setType("text/plain");
                } else if (uris.size() == 1) {
                    i = new Intent(Intent.ACTION_SEND);
                    i.setType(type);
                    i.putExtra(Intent.EXTRA_STREAM, uris.get(0));
                    i.setClipData(ClipData.newRawUri("", uris.get(0)));
                } else {
                    i = new Intent(Intent.ACTION_SEND_MULTIPLE);
                    i.setType(type);
                    i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
                    ClipData cd = ClipData.newRawUri("", uris.get(0));
                    for (int k = 1; k < uris.size(); k++) cd.addItem(new ClipData.Item(uris.get(k)));
                    i.setClipData(cd);
                }
                if (text != null && !text.isEmpty()) i.putExtra(Intent.EXTRA_TEXT, text);
                if (title != null && !title.isEmpty()) i.putExtra(Intent.EXTRA_SUBJECT, title);
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                final Intent ch = Intent.createChooser(i, "Partager");
                runOnUiThread(() -> startActivity(ch));
                cb(id, "ok", "");
            } catch (Exception e) {
                cb(id, "error", String.valueOf(e.getMessage()));
            }
        }

        @JavascriptInterface
        public void printPage(String name) {
            runOnUiThread(() -> {
                PrintManager pm = (PrintManager) getSystemService(PRINT_SERVICE);
                String n = name == null || name.isEmpty() ? "Or Note To Be" : name;
                pm.print(n, web.createPrintDocumentAdapter(n), new PrintAttributes.Builder().build());
            });
        }

        @JavascriptInterface
        public void printPdf(String name, String b64) {
            try {
                File dir = new File(getCacheDir(), "print");
                dir.mkdirs();
                File f = new File(dir, "impression.pdf");
                try (OutputStream out = new FileOutputStream(f)) {
                    out.write(Base64.decode(b64, Base64.DEFAULT));
                }
                String n = name == null || name.isEmpty() ? "Or Note To Be" : name;
                runOnUiThread(() -> printPdfFile(n, f));
            } catch (Exception e) {
                toast("Impression impossible");
            }
        }

        /** Ouvre le réglage Android voulu (aide : autorisations). */
        @JavascriptInterface
        public void openSettings(String what) {
            runOnUiThread(() -> {
                Intent i;
                switch (what == null ? "" : what) {
                    case "voice":
                        i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:com.google.android.googlequicksearchbox"));
                        if (i.resolveActivity(getPackageManager()) == null || !hasPkg("com.google.android.googlequicksearchbox")) i = new Intent(Settings.ACTION_VOICE_INPUT_SETTINGS);
                        break;
                    case "lock": i = new Intent(Settings.ACTION_SECURITY_SETTINGS); break;
                    case "voicein": i = new Intent(Settings.ACTION_VOICE_INPUT_SETTINGS); break;
                    case "defaults": i = new Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS); break;
                    case "install":
                        i = Build.VERSION.SDK_INT >= 26 ? new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES) : new Intent(Settings.ACTION_SECURITY_SETTINGS);
                        break;
                    default: i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()));
                }
                try { startActivity(i); }
                catch (Exception e) {
                    try { startActivity(new Intent(Settings.ACTION_SETTINGS)); } catch (Exception e2) { toast("Ouvrez les Paramètres du téléphone"); }
                }
            });
        }

        /** Reconnaissance 100 % sur le téléphone disponible (Android 12+) ? */
        @JavascriptInterface
        public boolean canOnDevice() {
            return Build.VERSION.SDK_INT >= 31 && android.speech.SpeechRecognizer.isOnDeviceRecognitionAvailable(MainActivity.this);
        }

        /** Services de reconnaissance vocale présents sur le téléphone (JSON). */
        @JavascriptInterface
        public String voiceList() {
            JSONArray a = new JSONArray();
            try {
                PackageManager pm = getPackageManager();
                for (android.content.pm.ResolveInfo ri : pm.queryIntentServices(new Intent(android.speech.RecognitionService.SERVICE_INTERFACE), 0)) {
                    JSONObject o = new JSONObject();
                    o.put("pkg", ri.serviceInfo.packageName);
                    o.put("cls", ri.serviceInfo.name);
                    String app = String.valueOf(ri.serviceInfo.applicationInfo.loadLabel(pm));
                    String svc = String.valueOf(ri.loadLabel(pm));
                    o.put("label", svc.equals(app) ? app : app + " · " + svc);
                    a.put(o);
                }
            } catch (Exception e) {}
            return a.toString();
        }

        /** Dictée avec un service précis (demande l'accès au micro si besoin). */
        @JavascriptInterface
        public void voiceWith(String id, String pkg, String cls, boolean offline) {
            runOnUiThread(() -> {
                if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    pendingVoice = new String[]{id, pkg, cls, offline ? "1" : "0"};
                    requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, 11);
                    return;
                }
                voiceStart(id, pkg, cls, offline);
            });
        }

        /** Langue de la dictée : "fr-FR" ou "en-US". */
        @JavascriptInterface
        public void setVoiceLang(String l) { if (l != null && l.matches("[a-z]{2}-[A-Z]{2}")) { voiceLang = l; PostitWidget.prefs(MainActivity.this).edit().putString("voiceLang", l).apply(); } }
        @JavascriptInterface
        public void setAppLang(String l) { appEn = "en".equals(l); }
        /** Couleur de la barre d'état et de la barre de navigation selon le thème de l'appli */
        @JavascriptInterface
        public void setBars(String top, String bottom) {
            runOnUiThread(() -> {
                try {
                    if (top != null && top.matches("#[0-9a-fA-F]{6}")) getWindow().setStatusBarColor(android.graphics.Color.parseColor(top));
                    if (bottom != null && bottom.matches("#[0-9a-fA-F]{6}")) getWindow().setNavigationBarColor(android.graphics.Color.parseColor(bottom));
                } catch (Exception e) { }
            });
        }

        /** Dictée vocale disponible ? */
        @JavascriptInterface
        public boolean canVoice() {
            return new Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).resolveActivity(getPackageManager()) != null;
        }

        /** Ouvre la dictée d'Android et renvoie le texte reconnu. */
        @JavascriptInterface
        public void voice(String id) { voiceOpts(id, false); }

        /** offline = demander une reconnaissance sur le téléphone uniquement (si le service vocal le permet). */
        @JavascriptInterface
        public void voiceOpts(String id, boolean offline) {
            runOnUiThread(() -> {
                try {
                    Intent i = new Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
                    i.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
                    i.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, voiceLang);
                    i.putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, voiceLang.startsWith("en") ? "Speak" : "Parlez");
                    if (offline) i.putExtra(android.speech.RecognizerIntent.EXTRA_PREFER_OFFLINE, true);
                    voiceId = id;
                    startActivityForResult(i, REQ_VOICE);
                } catch (Exception e) { voiceId = null; cb(id, "error", "dictée indisponible"); }
            });
        }

        /** Empreinte (ou code du téléphone) disponible ? */
        @JavascriptInterface
        public boolean canBio() {
            if (Build.VERSION.SDK_INT < 29) return false;
            android.app.KeyguardManager km = (android.app.KeyguardManager) getSystemService(KEYGUARD_SERVICE);
            return km != null && km.isDeviceSecure();
        }

        /** Demande l'empreinte, avec le code du téléphone en secours. */
        @JavascriptInterface
        public void bioAuth(String id, String title) {
            if (Build.VERSION.SDK_INT < 29) { cb(id, "error", "non disponible"); return; }
            runOnUiThread(() -> {
                try {
                    android.hardware.biometrics.BiometricPrompt.Builder b = new android.hardware.biometrics.BiometricPrompt.Builder(MainActivity.this)
                        .setTitle(title == null || title.isEmpty() ? "Or Note To Be" : title)
                        .setSubtitle(tr("Empreinte ou code du téléphone"));
                    if (Build.VERSION.SDK_INT >= 30)
                        b.setAllowedAuthenticators(android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_WEAK
                            | android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL);
                    else b.setDeviceCredentialAllowed(true);
                    b.build().authenticate(new CancellationSignal(), getMainExecutor(),
                        new android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                            @Override public void onAuthenticationSucceeded(android.hardware.biometrics.BiometricPrompt.AuthenticationResult r) { cb(id, "ok", ""); }
                            @Override public void onAuthenticationError(int code, CharSequence msg) { cb(id, "cancel", String.valueOf(msg)); }
                        });
                } catch (Exception e) { cb(id, "error", String.valueOf(e.getMessage())); }
            });
        }
    }
}
