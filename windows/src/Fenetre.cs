using System;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.Linq;
using System.Reflection;
using System.Threading.Tasks;
using System.Windows.Forms;
using Microsoft.Web.WebView2.Core;
using Microsoft.Web.WebView2.WinForms;

namespace OrNoteToBe
{
    sealed class Fenetre : Form
    {
        // Les notes sont liées à cette adresse interne : NE JAMAIS LA CHANGER, elles deviendraient invisibles.
        const string Hote = "ornotetobe.example";
        const string Accueil = "https://" + Hote + "/index.html";
        static readonly Color Fond = ColorTranslator.FromHtml("#2b1d3a");

        readonly WebView2 vue = new WebView2 { Dock = DockStyle.Fill, DefaultBackgroundColor = Fond };
        readonly Timer minuteur = new Timer { Interval = 20000 };
        string dossier;
        readonly string cible; // dossier à ouvrir au démarrage
        bool pretAFermer, pagePrete;

        public Fenetre(string cible)
        {
            this.cible = cible;
            Text = "Or Note To Be";
            BackColor = Fond;
            Icon = Icon.ExtractAssociatedIcon(Application.ExecutablePath);
            MinimumSize = new Size(380, 480);
            StartPosition = FormStartPosition.Manual;
            RetrouverPlace();
            Controls.Add(vue);
            Load += async (s, e) => await Demarrer();
            FormClosing += Fermer;
            minuteur.Tick += async (s, e) =>
            {
                minuteur.Interval = 6 * 3600 * 1000;
                await VersionsWeb.Chercher(VersionsWeb.Numero(dossier)); // servira au prochain démarrage
            };
        }

        protected override void OnHandleCreated(EventArgs e)
        {
            base.OnHandleCreated(e);
            Windows.ColorerTitre(Handle, Fond, Color.White);
        }

        protected override void WndProc(ref Message m)
        {
            if (m.Msg == Programme.MsgMontrer)
            {
                if (WindowState == FormWindowState.Minimized) WindowState = FormWindowState.Normal;
                Windows.SetForegroundWindow(Handle);
                Activate();
                OuvrirDemande();
            }
            base.WndProc(ref m);
        }

        async Task Demarrer()
        {
            try
            {
                dossier = VersionsWeb.Meilleure();
                VersionsWeb.Ranger(dossier);
                var env = await CoreWebView2Environment.CreateAsync(null, Dossiers.Donnees,
                    new CoreWebView2EnvironmentOptions(Environment.GetEnvironmentVariable("ORNOTE_ESSAI"), "fr-FR"));
                await vue.EnsureCoreWebView2Async(env);
                var c = vue.CoreWebView2;
                c.Settings.AreDevToolsEnabled = false;
                c.Settings.IsStatusBarEnabled = false;
                c.Settings.IsPasswordAutosaveEnabled = false;
                c.Settings.IsGeneralAutofillEnabled = false;
                c.PermissionRequested += Autoriser;
                c.NewWindowRequested += NouvelleFenetre;
                c.NavigationStarting += (s, e) =>
                {
                    if (EstAppli(e.Uri) || e.Uri.StartsWith("blob:") || e.Uri.StartsWith("about:")) return;
                    e.Cancel = true;
                    OuvrirDehors(e.Uri);
                };
                c.DownloadStarting += Telecharger;
                c.WebMessageReceived += Message;
                c.ProcessFailed += (s, e) =>
                {
                    Dossiers.Noter("moteur arrêté : " + e.ProcessFailedKind);
                    if (e.ProcessFailedKind == CoreWebView2ProcessFailedKind.RenderProcessExited) c.Reload();
                };
                await c.AddScriptToExecuteOnDocumentCreatedAsync(LirePont());
                await UtiliserVersion();
                await ProtegerNotes(c);
                Raccourcis.Reprendre(); // demande oubliée d'une autre fois
                c.DOMContentLoaded += (s, e) => { pagePrete = true; OuvrirDemande(); };
                c.Navigate(cible == null ? Accueil : Accueil + "#" + cible);
                vue.Focus();
                minuteur.Start();
            }
            catch (WebView2RuntimeNotFoundException)
            {
                if (MessageBox.Show("Il manque un composant gratuit de Microsoft (WebView2) pour afficher l'appli.\n\nOuvrir la page de téléchargement ?",
                    Text, MessageBoxButtons.YesNo, MessageBoxIcon.Information) == DialogResult.Yes)
                    OuvrirDehors("https://go.microsoft.com/fwlink/p/?LinkId=2124703");
                pretAFermer = true;
                Close();
            }
            catch (Exception e)
            {
                Dossiers.Noter("démarrage : " + e);
                MessageBox.Show("Or Note To Be n'a pas pu démarrer. Vos notes ne sont pas touchées.\n\nRedémarrez le PC et réessayez.\n\nDétail : " + e.Message,
                    Text, MessageBoxButtons.OK, MessageBoxIcon.Warning);
                pretAFermer = true;
                Close();
            }
        }

        /// <summary>Interdit au moteur d'effacer les notes quand le disque est presque plein.</summary>
        static async Task ProtegerNotes(CoreWebView2 c)
        {
            try
            {
                await c.CallDevToolsProtocolMethodAsync("Browser.setPermission",
                    "{\"permission\":{\"name\":\"persistent-storage\"},\"setting\":\"granted\",\"origin\":\"https://" + Hote + "\"}");
            }
            catch (Exception e) { Dossiers.Noter("protection du stockage : " + e.Message); }
        }

        /// <summary>Un raccourci du bureau a été ouvert pendant que l'appli tourne.</summary>
        void OuvrirDemande()
        {
            if (!pagePrete) return;
            var d = Raccourcis.Reprendre();
            if (d != null) Dire("ouvrir|" + d);
        }

        /// <summary>Branche l'adresse interne sur le dossier de la version choisie.</summary>
        async Task UtiliserVersion()
        {
            // Sans cela, le moteur pourrait ressortir les fichiers de l'ancienne version. Ne touche pas aux notes.
            await vue.CoreWebView2.Profile.ClearBrowsingDataAsync(CoreWebView2BrowsingDataKinds.DiskCache);
            vue.CoreWebView2.SetVirtualHostNameToFolderMapping(Hote, dossier, CoreWebView2HostResourceAccessKind.DenyCors);
        }

        static string LirePont()
        {
            using (var r = new StreamReader(Assembly.GetExecutingAssembly().GetManifestResourceStream("pont.js")))
                return r.ReadToEnd().Replace("__VERSION__", Assembly.GetExecutingAssembly().GetName().Version.ToString(3));
        }

        static bool EstAppli(string uri)
        {
            return Uri.TryCreate(uri, UriKind.Absolute, out var u) && u.Scheme == "https" && u.Host == Hote;
        }

        static void OuvrirDehors(string uri)
        {
            if (!Uri.TryCreate(uri, UriKind.Absolute, out var u)) return;
            if (u.Scheme != "https" && u.Scheme != "http" && u.Scheme != "mailto" && u.Scheme != "tel") return;
            try { Process.Start(new ProcessStartInfo(u.AbsoluteUri) { UseShellExecute = true }); }
            catch (Exception e) { Dossiers.Noter("lien : " + e.Message); }
        }

        static void Autoriser(object s, CoreWebView2PermissionRequestedEventArgs e)
        {
            if (!EstAppli(e.Uri)) { e.State = CoreWebView2PermissionState.Deny; return; }
            switch (e.PermissionKind)
            {
                case CoreWebView2PermissionKind.Microphone:
                case CoreWebView2PermissionKind.Notifications:
                case CoreWebView2PermissionKind.ClipboardRead:
                case CoreWebView2PermissionKind.FileReadWrite:
                case CoreWebView2PermissionKind.MultipleAutomaticDownloads:
                    e.State = CoreWebView2PermissionState.Allow;
                    break;
            }
        }

        static void NouvelleFenetre(object s, CoreWebView2NewWindowRequestedEventArgs e)
        {
            // Un document de l'appli (blob:) s'ouvre dans une fenêtre simple ; un site s'ouvre dans le navigateur.
            if (e.Uri.StartsWith("blob:https://" + Hote)) return;
            e.Handled = true;
            if (!EstAppli(e.Uri)) OuvrirDehors(e.Uri);
        }

        /// <summary>Les sauvegardes vont toujours au même endroit, facile à retrouver.</summary>
        void Telecharger(object s, CoreWebView2DownloadStartingEventArgs e)
        {
            var nom = Path.GetFileName(e.ResultFilePath);
            if (!nom.StartsWith("Or Note To Be - sauvegarde", StringComparison.OrdinalIgnoreCase)) return;
            try
            {
                Directory.CreateDirectory(Dossiers.Sauvegardes);
                var cible = Path.Combine(Dossiers.Sauvegardes, nom);
                for (var k = 2; File.Exists(cible); k++)
                    cible = Path.Combine(Dossiers.Sauvegardes, Path.GetFileNameWithoutExtension(nom) + " (" + k + ")" + Path.GetExtension(nom));
                e.ResultFilePath = cible;
                e.Handled = true;
                e.DownloadOperation.StateChanged += (o, a) =>
                {
                    if (e.DownloadOperation.State == CoreWebView2DownloadState.Completed) Dire("sauve");
                    else if (e.DownloadOperation.State == CoreWebView2DownloadState.Interrupted) Dire("sauve-rate");
                };
            }
            catch (Exception x) { Dossiers.Noter("sauvegarde : " + x.Message); }
        }

        void Dire(string message) { vue.CoreWebView2.PostWebMessageAsString(message); }

        async void Message(object s, CoreWebView2WebMessageReceivedEventArgs e)
        {
            if (!EstAppli(e.Source)) return;
            string m;
            try { m = e.TryGetWebMessageAsString(); } catch { return; }
            if (m.StartsWith("lan|")) { Relayer(m); return; }
            switch (m)
            {
                case "dictee":
                    vue.Focus();
                    if (!Windows.OuvrirDictee()) Dire("dictee-rate");
                    break;
                case "dossier-sauvegardes":
                    Directory.CreateDirectory(Dossiers.Sauvegardes);
                    Process.Start("explorer.exe", "\"" + Dossiers.Sauvegardes + "\"");
                    break;
                case "maj": // bouton « Mettre à jour » de l'appli
                    var neuf = await VersionsWeb.Chercher(VersionsWeb.Numero(dossier));
                    if (neuf != null) { dossier = neuf; await UtiliserVersion(); }
                    Dire("maj-faite");
                    break;
            }
        }

        /// <summary>« lan|numéro|cherche » ou « lan|numéro|durée|adresse|chemin|G ou P|corps ». Réponse : « lan|numéro|code|texte ».</summary>
        async void Relayer(string m)
        {
            var p = m.Split(new[] { '|' }, 7);
            if (p.Length < 3) return;
            try
            {
                Reseau.Reponse r;
                if (p[2] == "cherche")
                    r = new Reseau.Reponse { Code = 200, Texte = string.Join(",", await Task.Run(Reseau.Chercher)) };
                else if (p[2] == "bureau" && p.Length == 6)
                {
                    r = new Reseau.Reponse { Code = 500, Texte = "" };
                    try { Raccourcis.Creer(p[3], Uri.UnescapeDataString(p[4]), p[5].Split(',')); r.Code = 200; }
                    catch (Exception x) { Dossiers.Noter("raccourci : " + x.Message); }
                }
                else if (p.Length == 7 && int.TryParse(p[2], out var ms))
                    r = await Task.Run(() => Reseau.Demander(p[3], p[4], p[5] == "P" ? p[6] : null, ms));
                else return;
                if (!IsDisposed && vue.CoreWebView2 != null) Dire("lan|" + p[1] + "|" + r.Code + "|" + r.Texte);
            }
            catch (Exception e) { Dossiers.Noter("wifi : " + e.Message); }
        }

        /// <summary>Enregistre la note en cours de frappe avant de fermer.</summary>
        async void Fermer(object s, FormClosingEventArgs e)
        {
            GarderPlace();
            if (pretAFermer || vue.CoreWebView2 == null) return;
            pretAFermer = true;
            e.Cancel = true;
            try
            {
                var fin = vue.CoreWebView2.ExecuteScriptAsync("window.__pcFermer&&window.__pcFermer()");
                await Task.WhenAny(fin, Task.Delay(1500));
                await Task.Delay(300);
            }
            catch { }
            Close();
        }

        void RetrouverPlace()
        {
            var ecran = Screen.PrimaryScreen.WorkingArea;
            var l = Math.Min(1200, ecran.Width * 9 / 10);
            var h = Math.Min(840, ecran.Height * 9 / 10);
            Bounds = new Rectangle(ecran.X + (ecran.Width - l) / 2, ecran.Y + (ecran.Height - h) / 2, l, h);
            try
            {
                if (!File.Exists(Dossiers.Fenetre)) return;
                var v = File.ReadAllText(Dossiers.Fenetre).Split(' ').Select(int.Parse).ToArray();
                var r = new Rectangle(v[0], v[1], v[2], v[3]);
                // Écran débranché depuis : on revient au centre.
                var visible = Screen.AllScreens.Any(x =>
                {
                    var i = Rectangle.Intersect(x.WorkingArea, r);
                    return i.Width > 200 && i.Height > 150;
                });
                if (visible) Bounds = r;
                if (v[4] == 1) WindowState = FormWindowState.Maximized;
            }
            catch { }
        }

        void GarderPlace()
        {
            try
            {
                var r = WindowState == FormWindowState.Normal ? Bounds : RestoreBounds;
                Directory.CreateDirectory(Dossiers.Base);
                File.WriteAllText(Dossiers.Fenetre, string.Join(" ", r.X, r.Y, r.Width, r.Height,
                    WindowState == FormWindowState.Maximized ? 1 : 0));
            }
            catch { }
        }
    }
}
