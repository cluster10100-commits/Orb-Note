using System;
using System.IO;

namespace OrNoteToBe
{
    /// <summary>Tous les emplacements utilisés, à un seul endroit.</summary>
    static class Dossiers
    {
        public static readonly string Base = Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Or Note To Be");
        /// <summary>Les notes (base du moteur web). Jamais touché par l'installeur ni par les mises à jour.</summary>
        public static readonly string Donnees = Path.Combine(Base, "Donnees");
        /// <summary>Versions de l'appli téléchargées après l'installation.</summary>
        public static readonly string Versions = Path.Combine(Base, "Versions");
        /// <summary>Version de l'appli livrée avec l'installeur.</summary>
        public static readonly string Livree = Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "web");
        public static readonly string Fenetre = Path.Combine(Base, "fenetre.txt");
        public static readonly string Journal = Path.Combine(Base, "journal.txt");

        public static string Sauvegardes
        {
            get
            {
                return Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.MyDocuments),
                    "Or Note To Be", "Sauvegardes");
            }
        }

        public static void Noter(string message)
        {
            try
            {
                Directory.CreateDirectory(Base);
                if (File.Exists(Journal) && new FileInfo(Journal).Length > 200000) File.Delete(Journal);
                File.AppendAllText(Journal, DateTime.Now.ToString("yyyy-MM-dd HH:mm:ss") + " " + message + Environment.NewLine);
            }
            catch { /* le journal ne doit jamais gêner l'appli */ }
        }
    }
}
