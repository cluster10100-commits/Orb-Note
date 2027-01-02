using System;
using System.Collections.Generic;
using System.IO;
using System.Net.Http;
using System.Net.Http.Headers;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;
using System.Threading.Tasks;

namespace OrNoteToBe
{
    /// <summary>
    /// L'appli elle-même (index.html et ses fichiers) est lue sur le disque : elle s'ouvre sans Internet.
    /// Une version plus récente est téléchargée entière, vérifiée, puis seulement utilisée.
    /// </summary>
    static class VersionsWeb
    {
        const string SourceOfficielle = "https://cluster10100-commits.github.io/Orb-Note/";
        static readonly string Source = Environment.GetEnvironmentVariable("ORNOTE_SOURCE") ?? SourceOfficielle;
        static readonly SemaphoreSlim Verrou = new SemaphoreSlim(1, 1);

        static int NumeroDe(string sw)
        {
            var m = Regex.Match(sw, @"classeur-v(\d{1,6})");
            return m.Success ? int.Parse(m.Groups[1].Value) : 0;
        }

        public static int Numero(string dossier)
        {
            try
            {
                var sw = Path.Combine(dossier, "sw.js");
                return File.Exists(sw) && File.Exists(Path.Combine(dossier, "index.html"))
                    ? NumeroDe(File.ReadAllText(sw)) : 0;
            }
            catch { return 0; }
        }

        /// <summary>Le dossier de la version la plus récente présente sur ce PC.</summary>
        public static string Meilleure()
        {
            var choix = Dossiers.Livree;
            var n = Numero(choix);
            if (Directory.Exists(Dossiers.Versions))
                foreach (var d in Directory.GetDirectories(Dossiers.Versions, "v*"))
                {
                    var k = Numero(d);
                    if (k > n) { n = k; choix = d; }
                }
            return choix;
        }

        /// <summary>Efface les versions téléchargées devenues inutiles.</summary>
        public static void Ranger(string garder)
        {
            if (!Directory.Exists(Dossiers.Versions)) return;
            foreach (var d in Directory.GetDirectories(Dossiers.Versions))
                if (!string.Equals(d, garder, StringComparison.OrdinalIgnoreCase))
                    try { Directory.Delete(d, true); } catch { }
        }

        /// <summary>Télécharge la version en ligne si elle est plus récente. Renvoie son dossier, sinon null.</summary>
        public static async Task<string> Chercher(int actuelle)
        {
            await Verrou.WaitAsync().ConfigureAwait(false);
            string temp = null;
            try
            {
                using (var http = new HttpClient { Timeout = TimeSpan.FromSeconds(30) })
                {
                    http.DefaultRequestHeaders.CacheControl = new CacheControlHeaderValue { NoCache = true };
                    var suffixe = "?t=" + DateTime.UtcNow.Ticks;
                    var sw = await http.GetStringAsync(Source + "sw.js" + suffixe).ConfigureAwait(false);
                    var n = NumeroDe(sw);
                    if (n <= actuelle) return null;
                    var final = Path.Combine(Dossiers.Versions, "v" + n);
                    if (Numero(final) == n) return final;

                    temp = Path.Combine(Dossiers.Versions, "en-cours");
                    if (Directory.Exists(temp)) Directory.Delete(temp, true);
                    foreach (var f in Fichiers(sw))
                    {
                        var octets = await http.GetByteArrayAsync(Source + f + suffixe).ConfigureAwait(false);
                        if (octets.Length == 0) throw new InvalidDataException("fichier vide : " + f);
                        // Pendant une publication, le site peut mélanger deux versions : on attend la prochaine fois.
                        if (f == "index.html" && !Encoding.UTF8.GetString(octets).Contains("WEBV='" + n + "'"))
                            throw new InvalidDataException("publication en cours");
                        var cible = Path.Combine(temp, f.Replace('/', Path.DirectorySeparatorChar));
                        Directory.CreateDirectory(Path.GetDirectoryName(cible));
                        File.WriteAllBytes(cible, octets);
                    }
                    File.WriteAllText(Path.Combine(temp, "sw.js"), sw);
                    if (Directory.Exists(final)) Directory.Delete(final, true);
                    Directory.Move(temp, final);
                    Dossiers.Noter("version " + n + " téléchargée");
                    return final;
                }
            }
            catch (Exception e)
            {
                Dossiers.Noter("mise à jour remise à plus tard : " + e.Message);
                try { if (temp != null && Directory.Exists(temp)) Directory.Delete(temp, true); } catch { }
                return null;
            }
            finally { Verrou.Release(); }
        }

        /// <summary>La liste des fichiers est celle que sw.js garde pour le hors-ligne.</summary>
        static IEnumerable<string> Fichiers(string sw)
        {
            var bloc = Regex.Match(sw, @"CORE=\[(.*?)\]", RegexOptions.Singleline).Groups[1].Value;
            var liste = new List<string>();
            foreach (Match m in Regex.Matches(bloc, "'([^']+)'"))
            {
                var f = m.Groups[1].Value;
                if (f == "./") continue;
                if (!Regex.IsMatch(f, @"^[A-Za-z0-9_\-]+([./][A-Za-z0-9_\-]+)*$"))
                    throw new InvalidDataException("nom de fichier refusé : " + f);
                liste.Add(f);
            }
            if (!liste.Contains("index.html")) throw new InvalidDataException("liste de fichiers illisible");
            return liste;
        }
    }
}
