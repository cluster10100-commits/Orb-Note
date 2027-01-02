using System;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.Linq;
using System.Net;
using System.Net.Http;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;
using System.Threading.Tasks;

namespace OrNoteToBe
{
    /// <summary>
    /// Parle au téléphone directement sur le réseau de la maison. Ne lit rien : tout arrive déjà chiffré de la page.
    /// Seules les adresses privées, les ports et les chemins d'Or Note To Be sont permis.
    /// </summary>
    static class Reseau
    {
        static readonly int[] Ports = { 47821, 47822, 47823, 47824 };
        static readonly Regex Chemin = new Regex(@"^/orb/(ping|pair|hi|tx|rx)(\?[a-f0-9]{0,64})?$");
        static readonly HttpClient Http = Creer();

        public sealed class Reponse { public int Code; public string Texte; }

        static HttpClient Creer()
        {
            ServicePointManager.DefaultConnectionLimit = 64;
            ServicePointManager.Expect100Continue = false;
            return new HttpClient(new HttpClientHandler { UseProxy = false, AllowAutoRedirect = false, UseCookies = false })
            {
                Timeout = Timeout.InfiniteTimeSpan,
                MaxResponseContentBufferSize = 8 * 1024 * 1024
            };
        }

        static bool Privee(IPAddress a)
        {
            var o = a.GetAddressBytes();
            return o.Length == 4 && (o[0] == 10 || (o[0] == 172 && o[1] >= 16 && o[1] < 32) || (o[0] == 192 && o[1] == 168));
        }

        /// <summary>corps == null : simple lecture. Code 0 : pas de réponse.</summary>
        public static async Task<Reponse> Demander(string hote, string chemin, string corps, int ms)
        {
            var rien = new Reponse { Code = 0, Texte = "" };
            var p = hote.Split(':');
            if (p.Length != 2 || !IPAddress.TryParse(p[0], out var ip) || !Privee(ip)
                || !int.TryParse(p[1], out var port) || !Ports.Contains(port) || !Chemin.IsMatch(chemin)) return rien;
            try
            {
                using (var fin = new CancellationTokenSource(Math.Max(100, Math.Min(ms, 60000))))
                using (var q = new HttpRequestMessage(corps == null ? HttpMethod.Get : HttpMethod.Post, "http://" + ip + ":" + port + chemin))
                {
                    if (corps != null) q.Content = new StringContent(corps, Encoding.UTF8, "text/plain");
                    using (var r = await Http.SendAsync(q, HttpCompletionOption.ResponseContentRead, fin.Token).ConfigureAwait(false))
                        return new Reponse { Code = (int)r.StatusCode, Texte = await r.Content.ReadAsStringAsync().ConfigureAwait(false) };
                }
            }
            catch { return rien; }
        }

        /// <summary>Cherche les téléphones où Or Note To Be est ouvert, sur les vrais réseaux de ce PC. Renvoie « ip:port ».</summary>
        public static async Task<List<string>> Chercher()
        {
            var ips = Voisins();
            foreach (var groupe in new[] { Ports.Take(1), Ports.Skip(1) })
            {
                var trouves = new ConcurrentBag<string>();
                var place = new SemaphoreSlim(128);
                await Task.WhenAll(ips.SelectMany(ip => groupe.Select(async port =>
                {
                    await place.WaitAsync().ConfigureAwait(false);
                    try
                    {
                        if (await Ouvert(ip, port).ConfigureAwait(false)
                            && (await Demander(ip + ":" + port, "/orb/ping", null, 2500).ConfigureAwait(false)).Texte == "orb1")
                            trouves.Add(ip + ":" + port);
                    }
                    finally { place.Release(); }
                }))).ConfigureAwait(false);
                if (trouves.Count > 0) return trouves.ToList();
            }
            return new List<string>();
        }

        static async Task<bool> Ouvert(string ip, int port)
        {
            using (var c = new TcpClient(AddressFamily.InterNetwork))
            {
                var essai = c.ConnectAsync(ip, port);
                var fini = await Task.WhenAny(essai, Task.Delay(900)).ConfigureAwait(false);
                if (fini == essai) return essai.Status == TaskStatus.RanToCompletion;
                _ = essai.ContinueWith(t => t.Exception); // évite une erreur tardive
                return false;
            }
        }

        /// <summary>Box d'abord (c'est le téléphone en partage de connexion), puis les 254 adresses autour du PC.</summary>
        static List<string> Voisins()
        {
            var cartes = NetworkInterface.GetAllNetworkInterfaces()
                .Where(n => n.OperationalStatus == OperationalStatus.Up && n.NetworkInterfaceType != NetworkInterfaceType.Loopback)
                .Select(n => n.GetIPProperties()).ToList();
            bool Passerelle(IPInterfaceProperties p) { return p.GatewayAddresses.Any(g => g.Address.AddressFamily == AddressFamily.InterNetwork && !g.Address.Equals(IPAddress.Any)); }
            // Les réseaux internes (machines virtuelles…) n'ont pas de box : on les ignore.
            if (cartes.Any(Passerelle)) cartes = cartes.Where(Passerelle).ToList();
            var liste = cartes.SelectMany(c => c.GatewayAddresses).Select(g => g.Address).Where(Privee).Select(a => a.ToString()).ToList();
            foreach (var net in cartes.SelectMany(c => c.UnicastAddresses).Select(u => u.Address).Where(Privee)
                .Select(a => Regex.Replace(a.ToString(), @"\d+$", "")).Distinct().Take(4))
                liste.AddRange(Enumerable.Range(1, 254).Select(i => net + i));
            return liste.Distinct().ToList();
        }
    }
}
