using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Reflection;
using System.Text.RegularExpressions;
using System.Windows.Forms;

namespace OrNoteToBe
{
    /// <summary>Raccourcis du bureau qui ouvrent directement un dossier ou une fiche (« --ouvrir d-… »).</summary>
    static class Raccourcis
    {
        const string Option = "--ouvrir ";
        static readonly Regex Cible = new Regex(@"^[dfp]-[A-Za-z0-9_\-]{1,80}$");
        static readonly string Icones = Path.Combine(Dossiers.Base, "Raccourcis");
        static readonly string Demande = Path.Combine(Dossiers.Base, "ouvrir.txt");

        /// <summary>La cible demandée au lancement, ou null.</summary>
        public static string Lire(string[] args)
        {
            return args.Length == 2 && args[0] == Option.Trim() && Cible.IsMatch(args[1]) ? args[1] : null;
        }

        /// <summary>L'appli est déjà ouverte : on lui laisse la demande.</summary>
        public static void Deposer(string cible)
        {
            Directory.CreateDirectory(Dossiers.Base);
            File.WriteAllText(Demande, cible);
        }

        public static string Reprendre()
        {
            try
            {
                if (!File.Exists(Demande)) return null;
                var c = File.ReadAllText(Demande);
                File.Delete(Demande);
                return Cible.IsMatch(c) ? c : null;
            }
            catch { return null; }
        }

        public static void Creer(string cible, string nom, string[] images)
        {
            if (!Cible.IsMatch(cible)) throw new ArgumentException("cible refusée");
            Directory.CreateDirectory(Icones);
            // Nom nouveau à chaque fois : Windows garde longtemps les anciennes icônes en mémoire.
            var ico = Path.Combine(Icones, cible + "-" + DateTime.UtcNow.Ticks.ToString("x") + ".ico");
            File.WriteAllBytes(ico, Icone(images.Select(Convert.FromBase64String).ToList()));

            var bureau = Environment.GetFolderPath(Environment.SpecialFolder.DesktopDirectory);
            var propre = Regex.Replace(string.Concat(nom.Select(c => Path.GetInvalidFileNameChars().Contains(c) ? ' ' : c)), @"\s+", " ").Trim(' ', '.');
            if (propre.Length > 80) propre = propre.Substring(0, 80).Trim();
            if (propre == "" || Regex.IsMatch(propre, @"^(con|prn|aux|nul|com\d|lpt\d)(\..*)?$", RegexOptions.IgnoreCase)) propre = "Dossier " + propre;

            // Même dossier : on remplace son raccourci. Autre fichier du même nom : on n'y touche pas.
            var final = Path.Combine(bureau, propre + ".lnk");
            for (var k = 2; File.Exists(final) && Arguments(final) != Option + cible; k++)
                final = Path.Combine(bureau, propre + " (" + k + ").lnk");

            // L'outil de Windows refuse certains caractères (émojis) : on écrit sous un nom simple, puis on renomme.
            var temp = Path.Combine(Icones, "nouveau.lnk");
            File.Delete(temp);
            var l = Ouvrir(temp);
            Mettre(l, "TargetPath", Application.ExecutablePath);
            Mettre(l, "Arguments", Option + cible);
            Mettre(l, "WorkingDirectory", Path.GetDirectoryName(Application.ExecutablePath));
            Mettre(l, "IconLocation", ico + ",0");
            Mettre(l, "Description", "Or Note To Be");
            l.GetType().InvokeMember("Save", BindingFlags.InvokeMethod, null, l, null);
            File.Copy(temp, final, true);
            File.Delete(temp);
        }

        static object Ouvrir(string chemin)
        {
            var type = Type.GetTypeFromProgID("WScript.Shell", true);
            return type.InvokeMember("CreateShortcut", BindingFlags.InvokeMethod, null, Activator.CreateInstance(type), new object[] { chemin });
        }

        static void Mettre(object o, string nom, string valeur)
        {
            o.GetType().InvokeMember(nom, BindingFlags.SetProperty, null, o, new object[] { valeur });
        }

        static string Arguments(string lnk)
        {
            var copie = Path.Combine(Icones, "lecture.lnk");
            try
            {
                File.Copy(lnk, copie, true);
                var o = Ouvrir(copie);
                return (string)o.GetType().InvokeMember("Arguments", BindingFlags.GetProperty, null, o, null);
            }
            catch { return null; }
            finally { try { File.Delete(copie); } catch { } }
        }

        /// <summary>Fichier .ico fait d'images PNG carrées.</summary>
        static byte[] Icone(List<byte[]> png)
        {
            if (png.Count == 0 || png.Any(p => p.Length < 24 || p[0] != 0x89 || p[1] != 'P' || p.Length > 1000000)) throw new InvalidDataException("image refusée");
            using (var m = new MemoryStream())
            using (var w = new BinaryWriter(m))
            {
                w.Write((short)0); w.Write((short)1); w.Write((short)png.Count);
                var place = 6 + 16 * png.Count;
                foreach (var p in png)
                {
                    var cote = (p[18] << 8) | p[19];
                    w.Write((byte)cote); w.Write((byte)cote); // 256 s'écrit 0
                    w.Write((short)0); w.Write((short)1); w.Write((short)32);
                    w.Write(p.Length); w.Write(place);
                    place += p.Length;
                }
                foreach (var p in png) w.Write(p);
                return m.ToArray();
            }
        }
    }
}
