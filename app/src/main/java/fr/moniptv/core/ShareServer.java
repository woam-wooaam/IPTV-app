package fr.moniptv.core;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Web page on the home network from which a phone or computer downloads the recordings.
 * The address holds a random code, new each time: without it every request gets a 404.
 */
public final class ShareServer {
    /** Unknown content, or a preparation that failed. */
    public static final int FAILED = -1, READY = 100;

    public static final class Item { public String id, title, about; }
    public static final class Content { public File file; public String name, type; }

    public interface Source {
        List<Item> items();
        /** Starts the conversion to MP4 when needed. */
        void prepare(String id);
        /** 0 to 99 while converting, READY, or FAILED. */
        int progress(String id);
        String problem(String id);
        /** Null when unknown. original: the file as it is now, whatever its format. */
        Content open(String id, boolean original);
    }

    private final Source source;
    private final String code;
    private final ServerSocket socket;
    private final ExecutorService workers = Executors.newFixedThreadPool(6);
    private final Set<Socket> clients = new HashSet<>();
    private final AtomicInteger downloads = new AtomicInteger();

    public ShareServer(Source source) throws IOException {
        this.source = source;
        String letters = "abcdefghjkmnpqrstuvwxyz23456789"; // without the ones that look alike: it may be typed by hand
        SecureRandom r = new SecureRandom();
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 8; i++) b.append(letters.charAt(r.nextInt(letters.length())));
        code = b.toString();
        ServerSocket s = new ServerSocket();
        s.setReuseAddress(true);
        try { s.bind(new InetSocketAddress(8090)); } catch (IOException e) {
            s.close();
            s = new ServerSocket(0);
        }
        socket = s;
        new Thread(this::listen, "share").start();
    }

    /** Null without a home network. */
    public static String address() {
        String found = null;
        try {
            for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!n.isUp() || n.isLoopback() || n.isPointToPoint() || n.isVirtual()) continue;
                for (InetAddress a : Collections.list(n.getInetAddresses())) {
                    if (!(a instanceof Inet4Address) || !a.isSiteLocalAddress()) continue;
                    if (n.getName().startsWith("wlan") || n.getName().startsWith("eth")) return a.getHostAddress();
                    if (!n.getName().startsWith("rmnet") && found == null) found = a.getHostAddress(); // rmnet: mobile network
                }
            }
        } catch (SocketException e) { return null; }
        return found;
    }

    public String url(String host) { return "http://" + host + ":" + socket.getLocalPort() + "/" + code + "/"; }
    public int downloads() { return downloads.get(); }

    /** Also cuts the downloads that are running. */
    public void stop() {
        try { socket.close(); } catch (IOException ignored) { }
        synchronized (clients) { for (Socket s : clients) try { s.close(); } catch (IOException ignored) { } }
        workers.shutdownNow();
    }

    private void listen() {
        while (!socket.isClosed()) {
            Socket s = null;
            try {
                Socket got = s = socket.accept();
                workers.execute(() -> {
                    synchronized (clients) { clients.add(got); }
                    try (Socket c = got) {
                        if (socket.isClosed()) return;
                        c.setSoTimeout(20000);
                        serve(c);
                    } catch (IOException | RuntimeException e) {
                        // The browser closed the connection: nothing to do.
                    } finally {
                        synchronized (clients) { clients.remove(got); }
                    }
                });
            } catch (IOException | RuntimeException e) {
                // Came in just as the sharing stopped: without this the other side would wait for ever.
                if (s != null) try { s.close(); } catch (IOException ignored) { }
                if (socket.isClosed()) return;
            }
        }
    }

    private static String line(InputStream in) throws IOException {
        StringBuilder b = new StringBuilder();
        int c;
        while ((c = in.read()) >= 0 && c != '\n') {
            if (c != '\r') b.append((char) c);
            if (b.length() > 8000) throw new IOException("Demande trop longue");
        }
        return b.toString();
    }

    private void serve(Socket s) throws IOException {
        InputStream in = new BufferedInputStream(s.getInputStream());
        OutputStream out = new BufferedOutputStream(s.getOutputStream(), 1 << 16);
        String[] first = line(in).split(" ");
        Map<String, String> headers = new HashMap<>();
        String l;
        while (!(l = line(in)).isEmpty() && headers.size() < 100) {
            int c = l.indexOf(':');
            if (c > 0) headers.put(l.substring(0, c).toLowerCase(Locale.ROOT), l.substring(c + 1).trim());
        }
        if (first.length < 2) return;
        String method = first[0], path = first[1], base = "/" + code;
        boolean read = method.equals("GET") || method.equals("HEAD");
        if (path.equals(base) && read) { reply(out, "302 Found", "text/plain", "", "Location: " + base + "/\r\n"); return; }
        if (!path.startsWith(base + "/")) { reply(out, "404 Not Found", "text/plain", "Introuvable", ""); return; }
        String[] p = path.substring(base.length() + 1).split("/");
        if (p[0].isEmpty() && read) reply(out, "200 OK", "text/html", page(), "");
        else if (p.length > 1 && p[0].equals("prepare") && method.equals("POST")) {
            source.prepare(p[1]);
            reply(out, "200 OK", "application/json", "{}", "");
        } else if (p.length > 1 && p[0].equals("status") && read) {
            int n = source.progress(p[1]);
            reply(out, "200 OK", "application/json", "{\"progress\":" + n + ",\"problem\":\"" + (n == FAILED ? json(source.problem(p[1])) : "") + "\"}", "");
        } else if (p.length > 1 && (p[0].equals("file") || p[0].equals("original")) && read) {
            Content c = source.open(p[1], p[0].equals("original"));
            if (c == null || !c.file.isFile()) reply(out, "404 Not Found", "text/plain", "Introuvable", "");
            else send(out, c, headers.get("range"), method.equals("HEAD"));
        } else reply(out, "404 Not Found", "text/plain", "Introuvable", "");
    }

    private static final String SAFE = "Cache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nX-Content-Type-Options: nosniff\r\nConnection: close\r\n\r\n";

    private static void reply(OutputStream out, String status, String type, String body, String extra) throws IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        out.write(("HTTP/1.1 " + status + "\r\nContent-Type: " + type + "; charset=utf-8\r\nContent-Length: " + b.length + "\r\n" + extra + SAFE).getBytes(StandardCharsets.UTF_8));
        out.write(b);
        out.flush();
    }

    /** With ranges, so that an interrupted download can go on. */
    private void send(OutputStream out, Content c, String range, boolean head) throws IOException {
        long size = Pieces.length(c.file), from = 0, to = size - 1;
        boolean part = false;
        if (range != null && range.matches("bytes=(\\d+-\\d*|-\\d+)")) {
            String r = range.substring(6);
            int d = r.indexOf('-');
            if (d == 0) from = Math.max(0, size - Long.parseLong(r.substring(1)));
            else {
                from = Long.parseLong(r.substring(0, d));
                if (d + 1 < r.length()) to = Math.min(to, Long.parseLong(r.substring(d + 1)));
            }
            part = true;
            if (from > to) { reply(out, "416 Range Not Satisfiable", "text/plain", "", "Content-Range: bytes */" + size + "\r\n"); return; }
        }
        String name = URLEncoder.encode(c.name, "UTF-8").replace("+", "%20");
        out.write(("HTTP/1.1 " + (part ? "206 Partial Content" : "200 OK") + "\r\nContent-Type: " + c.type + "\r\nContent-Length: " + (to - from + 1) + "\r\nAccept-Ranges: bytes\r\n"
                + (part ? "Content-Range: bytes " + from + "-" + to + "/" + size + "\r\n" : "")
                + "Content-Disposition: attachment; filename=\"" + Text.fold(c.name).replaceAll("[^a-z0-9 ._-]", "_") + "\"; filename*=UTF-8''" + name + "\r\n" + SAFE).getBytes(StandardCharsets.UTF_8));
        if (!head) {
            downloads.incrementAndGet();
            try (Pieces.Reader f = new Pieces.Reader(c.file)) {
                f.seek(from);
                byte[] b = new byte[1 << 16];
                long left = to - from + 1;
                int n;
                while (left > 0 && (n = f.read(b, 0, (int) Math.min(b.length, left))) > 0) {
                    out.write(b, 0, n);
                    left -= n;
                }
            } finally { downloads.decrementAndGet(); }
        }
        out.flush();
    }

    // ---- Page ----

    static String html(String s) { return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;"); }

    static String json(String s) {
        StringBuilder b = new StringBuilder();
        for (char c : (s == null ? "" : s).toCharArray()) b.append(c == '"' || c == '\\' ? "\\" + c : c < 32 ? " " : String.valueOf(c));
        return b.toString();
    }

    private String page() {
        StringBuilder b = new StringBuilder("<!DOCTYPE html><html lang=\"fr\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><title>Mes enregistrements</title><style>"
                + ":root{color-scheme:dark}body{margin:0;background:#10151f;color:#f1f4f9;font:16px/1.45 system-ui,sans-serif}main{max-width:42rem;margin:auto;padding:1.25rem}h1{font-size:1.5rem;margin:.5rem 0 .25rem}"
                + "p{color:#a3afc2;margin:.25rem 0}article{background:#1e2838;border-radius:14px;padding:1rem;margin:.75rem 0}h2{font-size:1.05rem;margin:0;overflow-wrap:anywhere}"
                + "button{font:inherit;font-weight:600;min-height:2.75rem;padding:0 1.1rem;margin:.75rem .75rem 0 0;border:0;border-radius:10px;background:#ffc145;color:#1b1503}button:disabled{opacity:.6}"
                + "a{color:#ffc145;display:inline-block;padding:.6rem 0}button:focus-visible,a:focus-visible{outline:3px solid #fff;outline-offset:2px}</style></head><body><main><h1>Mes enregistrements</h1><p>Garde l'écran de partage ouvert sur l'appareil pendant le téléchargement.</p>");
        List<Item> l = source.items();
        if (l.isEmpty()) b.append("<p>Aucun enregistrement terminé.</p>");
        for (Item i : l) b.append("<article><h2>").append(html(i.title)).append("</h2><p>").append(html(i.about)).append("</p><button data-id=\"").append(html(i.id)).append("\">Télécharger en MP4</button><a href=\"original/")
                .append(html(i.id)).append("\">Fichier d'origine</a><p role=\"status\"></p></article>");
        return b.append("</main><script>document.querySelectorAll('button').forEach(b=>b.onclick=async()=>{const id=b.dataset.id,s=b.parentNode.querySelector('[role=status]');b.disabled=true;s.textContent='Préparation…';"
                + "try{await fetch('prepare/'+id,{method:'POST'});for(;;){const r=await(await fetch('status/'+id)).json();if(r.progress===100)break;if(r.progress<0)throw r.problem||'Conversion impossible.';"
                + "s.textContent='Préparation : '+r.progress+' %';await new Promise(f=>setTimeout(f,1000))}s.textContent='Téléchargement lancé.';location.href='file/'+id}"
                + "catch(e){s.textContent=typeof e==='string'?e:'Appareil injoignable. Vérifie que son écran de partage est ouvert.'}b.disabled=false})</script></body></html>").toString();
    }
}
