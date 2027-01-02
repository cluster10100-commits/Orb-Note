package com.orbnote.app;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Petite porte d'entrée sur le wifi de la maison : le PC s'y adresse directement, sans Internet.
 * Elle ne lit ni n'enregistre rien : chaque demande est remise à la page (index.html, partie « LAN »),
 * qui vérifie que l'appareil est bien associé (tout est chiffré avec la clé de l'association) et répond.
 * Aucune dépendance à Android, pour pouvoir l'essayer sur un ordinateur.
 */
final class LanServer {
    /** Remet une demande à la page. */
    interface Page { void demande(int id, String action, String session, String corps); }

    private static final int[] PORTS = {47821, 47822, 47823, 47824};
    private static final int CORPS_MAX = 4 * 1024 * 1024, ENTETES_MAX = 16 * 1024, CLIENTS_MAX = 16, REPONSE_MS = 40000;

    private static final class Reponse {
        final int code; final String corps;
        Reponse(int code, String corps) { this.code = code; this.corps = corps; }
    }

    private final Page page;
    private final Map<Integer, LinkedBlockingQueue<Reponse>> attentes = new ConcurrentHashMap<>();
    private final AtomicInteger numero = new AtomicInteger(), clients = new AtomicInteger();
    private ServerSocket porte;

    LanServer(Page page) { this.page = page; }

    /** Ouvre la porte (sans effet si elle l'est déjà). Renvoie le port, ou 0 si c'est impossible. */
    synchronized int ouvrir() {
        if (porte != null && !porte.isClosed()) return porte.getLocalPort();
        for (int p : PORTS) {
            ServerSocket s = null;
            try {
                s = new ServerSocket();
                s.setReuseAddress(true);
                s.bind(new InetSocketAddress(p));
                porte = s;
                final ServerSocket ouverte = s;
                Thread t = new Thread(() -> accueillir(ouverte), "orb-wifi");
                t.setDaemon(true);
                t.start();
                return p;
            } catch (IOException e) {
                if (s != null) try { s.close(); } catch (IOException ignored) { }
            }
        }
        return 0;
    }

    synchronized void fermer() {
        if (porte != null) try { porte.close(); } catch (IOException ignored) { }
        porte = null;
    }

    /** Réponse de la page à une demande. */
    void repondre(int id, int code, String corps) {
        LinkedBlockingQueue<Reponse> q = attentes.get(id);
        if (q != null) q.offer(new Reponse(code, corps == null ? "" : corps));
    }

    /** Adresses de ce téléphone sur les réseaux privés, le wifi d'abord. */
    static List<String> adresses() {
        List<String> wifi = new ArrayList<>(), autres = new ArrayList<>();
        try {
            for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!n.isUp() || n.isLoopback() || n.isPointToPoint()) continue;
                for (InetAddress a : Collections.list(n.getInetAddresses())) {
                    if (!(a instanceof Inet4Address) || !a.isSiteLocalAddress()) continue;
                    String nom = n.getName();
                    if (nom.startsWith("rmnet") || nom.startsWith("ccmni") || nom.startsWith("dummy")) continue; // réseau mobile
                    (nom.contains("wlan") || nom.startsWith("ap") ? wifi : autres).add(a.getHostAddress());
                }
            }
        } catch (Exception ignored) { }
        wifi.addAll(autres);
        return wifi;
    }

    private static boolean local(InetAddress a) {
        return a.isSiteLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress();
    }

    private void accueillir(ServerSocket s) {
        while (!s.isClosed()) {
            final Socket c;
            try { c = s.accept(); } catch (IOException e) { if (s.isClosed()) return; continue; }
            // Seulement les appareils du réseau de la maison, et pas trop à la fois.
            if (!local(c.getInetAddress()) || clients.get() >= CLIENTS_MAX) { try { c.close(); } catch (IOException ignored) { } continue; }
            clients.incrementAndGet();
            Thread t = new Thread(() -> {
                try { c.setSoTimeout(15000); servir(c); }
                catch (Exception ignored) { }
                finally { clients.decrementAndGet(); try { c.close(); } catch (IOException ignored) { } }
            }, "orb-wifi-client");
            t.setDaemon(true);
            t.start();
        }
    }

    private void servir(Socket c) throws Exception {
        InputStream in = new BufferedInputStream(c.getInputStream(), 65536);
        String[] l = ligne(in, ENTETES_MAX).split(" ");
        if (l.length < 2) return;
        int taille = 0, lus = 0;
        for (String h; !(h = ligne(in, ENTETES_MAX)).isEmpty(); ) {
            lus += h.length();
            if (lus > ENTETES_MAX) return;
            int i = h.indexOf(':');
            if (i > 0 && h.substring(0, i).trim().equalsIgnoreCase("content-length")) taille = Integer.parseInt(h.substring(i + 1).trim());
        }
        OutputStream out = c.getOutputStream();
        String chemin = l[1], session = "";
        int q = chemin.indexOf('?');
        if (q >= 0) { session = chemin.substring(q + 1); chemin = chemin.substring(0, q); }
        if ("OPTIONS".equals(l[0])) { envoyer(out, 204, ""); return; }
        if ("/orb/ping".equals(chemin)) { envoyer(out, 200, "orb1"); return; }
        if (!"POST".equals(l[0]) || !chemin.matches("/orb/(pair|hi|tx|rx)") || !session.matches("[a-f0-9]{0,64}")) { envoyer(out, 404, ""); return; }
        if (taille < 0 || taille > CORPS_MAX) { envoyer(out, 413, ""); return; }
        byte[] corps = new byte[taille];
        for (int i = 0, n; i < taille; i += n) { n = in.read(corps, i, taille - i); if (n < 0) return; }

        int id = numero.incrementAndGet();
        LinkedBlockingQueue<Reponse> attente = new LinkedBlockingQueue<>();
        attentes.put(id, attente);
        try {
            page.demande(id, chemin.substring(5), session, new String(corps, StandardCharsets.UTF_8));
            Reponse r = attente.poll(REPONSE_MS, TimeUnit.MILLISECONDS);
            if (r == null) envoyer(out, 504, ""); else envoyer(out, r.code, r.corps);
        } finally { attentes.remove(id); }
    }

    private static String ligne(InputStream in, int max) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        for (int x; (x = in.read()) >= 0 && x != '\n'; ) {
            if (x != '\r') b.write(x);
            if (b.size() > max) throw new IOException("trop long");
        }
        return b.toString("UTF-8");
    }

    private static void envoyer(OutputStream out, int code, String corps) throws IOException {
        byte[] b = corps.getBytes(StandardCharsets.UTF_8);
        String h = "HTTP/1.1 " + code + " .\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: " + b.length
                + "\r\nAccess-Control-Allow-Origin: *\r\nAccess-Control-Allow-Headers: *\r\nAccess-Control-Allow-Private-Network: true"
                + "\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n";
        out.write(h.getBytes(StandardCharsets.US_ASCII));
        out.write(b);
        out.flush();
    }
}
