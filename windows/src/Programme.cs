using System;
using System.Threading;
using System.Windows.Forms;

namespace OrNoteToBe
{
    static class Programme
    {
        public static readonly int MsgMontrer = Windows.RegisterWindowMessage("OrNoteToBe.Montrer");

        [STAThread]
        static void Main(string[] args)
        {
            var cible = Raccourcis.Lire(args);
            // Une seule fenêtre : relancer l'appli ramène celle qui est déjà ouverte.
            using (var seul = new Mutex(true, "Local\\OrNoteToBe", out bool premier))
            {
                if (!premier)
                {
                    if (cible != null) Raccourcis.Deposer(cible);
                    Windows.AllowSetForegroundWindow(-1);
                    Windows.PostMessage((IntPtr)0xFFFF, MsgMontrer, IntPtr.Zero, IntPtr.Zero);
                    return;
                }
                Application.EnableVisualStyles();
                Application.SetCompatibleTextRenderingDefault(false);
                Application.ThreadException += (s, e) => Dossiers.Noter("erreur : " + e.Exception);
                Application.Run(new Fenetre(cible));
            }
        }
    }
}
