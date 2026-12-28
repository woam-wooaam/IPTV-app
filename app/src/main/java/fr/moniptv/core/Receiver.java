package fr.moniptv.core;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.JSONObject;

/** The TV side: answers searches, asks before accepting a new phone, and stores what it sends. */
public final class Receiver {
    private static final long MARGIN = 200_000_000, WEEK = 7L * 24 * 3600 * 1000;

    /** A complete file, ready to become a recording. */
    public static final class Received {
        public File dir;
        public String title, logo, from;
        public long started, durationMs, size;
    }

    public interface Host {
        String name();
        /** Secret given to this phone, or null when it was never accepted. */
        String token(String phone);
        /** Shows the question. The answer goes to accept() or refuse(). */
        void ask(String phone, String name, String code);
        void accepted(String phone, String name, String token);
        /** Folder of the recordings. */
        File folder();
        void started(String title, String from);
        /** Moves the file to its place. Runs on the network thread. */
        void received(Received r) throws IOException;
    }

    private static final class Question {
        String name, code;
        long since;
        /** null: not answered yet. */
        Boolean answer;
    }

    private final Host host;
    private final ServerSocket server;
    private final DatagramSocket search;
    private final ExecutorService workers = Executors.newFixedThreadPool(8);
    private final Map<String, Question> questions = new HashMap<>();
    private final ConcurrentHashMap<String, Socket> running = new ConcurrentHashMap<>();
    private final AtomicInteger transfers = new AtomicInteger();

    public Receiver(Host host) throws IOException { this(host, Link.PORT, Link.SEARCH_PORT); }

    /** Ports 0: any free one, for tests. */
    public Receiver(Host host, int port, int searchPort) throws IOException {
        this.host = host;
        server = new ServerSocket();
        server.setReuseAddress(true);
        server.bind(new InetSocketAddress(port));
        DatagramSocket d = null;
        try {
            d = new DatagramSocket(null);
            d.setReuseAddress(true);
            d.bind(new InetSocketAddress(searchPort));
        } catch (IOException e) {
            if (d != null) d.close();
            d = null; // the phone can still find the TV by its address
        }
        search = d;
        new Thread(this::listen, "receiver").start();
        if (search != null) new Thread(this::answerSearches, "receiver-search").start();
    }

    public int port() { return server.getLocalPort(); }
    public int searchPort() { return search == null ? -1 : search.getLocalPort(); }
    public boolean busy() { return transfers.get() > 0; }

    public void stop() {
        try { server.close(); } catch (IOException ignored) { }
        if (search != null) search.close();
        for (Socket s : running.values()) close(s);
        workers.shutdownNow();
    }

    private static void close(Socket s) { try { s.close(); } catch (IOException ignored) { } }

    public void answer(String phone, boolean yes) {
        synchronized (questions) {
            Question q = questions.get(phone);
            if (q != null) q.answer = yes;
        }
    }

    private void answerSearches() {
        byte[] b = new byte[256];
        while (!search.isClosed()) {
            try {
                DatagramPacket p = new DatagramPacket(b, b.length);
                search.receive(p);
                if (!home(p.getAddress()) || !new String(p.getData(), 0, p.getLength(), StandardCharsets.UTF_8).equals(Link.SEARCH)) continue;
                byte[] a = Link.message("app", "moniptv", "name", host.name(), "port", port()).toString().getBytes(StandardCharsets.UTF_8);
                search.send(new DatagramPacket(a, a.length, p.getSocketAddress()));
            } catch (IOException | RuntimeException e) {
                if (search.isClosed()) return;
            }
        }
    }

    private void listen() {
        while (!server.isClosed()) {
            try {
                Socket s = server.accept();
                if (!home(s.getInetAddress())) { close(s); continue; }
                workers.execute(() -> {
                    try (Socket c = s) {
                        c.setSoTimeout(30000);
                        InputStream in = new BufferedInputStream(c.getInputStream(), 1 << 16);
                        serve(c, in, c.getOutputStream());
                    } catch (IOException | RuntimeException e) {
                        // The phone went away: it resumes where it stopped.
                    }
                });
            } catch (IOException | RuntimeException e) {
                if (server.isClosed()) return;
            }
        }
    }

    /** Only devices of the home network. */
    static boolean home(InetAddress a) { return a.isSiteLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress() || a.getAddress().length == 16 && (a.getAddress()[0] & 0xFE) == 0xFC; }

    private static String text(JSONObject o, String k, int max) {
        String s = o.optString(k, "").replaceAll("\\p{Cntrl}", " ").trim();
        return s.length() > max ? s.substring(0, max) : s;
    }

    private void serve(Socket s, InputStream in, OutputStream out) throws IOException {
        JSONObject o = Link.read(in);
        String op = o.optString("op"), phone = o.optString("id");
        if (op.equals("who")) { Link.write(out, Link.message("app", "moniptv", "name", host.name(), "port", port())); return; }
        if (!phone.matches("[0-9a-f]{16,64}")) throw new IOException("Demande inconnue");
        if (op.equals("hello")) { Link.write(out, hello(o, phone)); return; }
        String token = host.token(phone);
        if (token == null || !MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8), o.optString("token").getBytes(StandardCharsets.UTF_8))) {
            Link.write(out, Link.message("state", "unknown"));
            return;
        }
        if (op.equals("send")) receive(s, in, out, o, phone);
    }

    private JSONObject hello(JSONObject o, String phone) {
        String name = text(o, "name", 40), code = text(o, "code", 4), known = host.token(phone);
        if (known != null && known.equals(o.optString("token"))) return Link.message("state", "ok", "token", known);
        if (!code.matches("\\d{4}")) return Link.message("state", "no");
        boolean ask = false;
        synchronized (questions) {
            Question q = questions.get(phone);
            long now = System.currentTimeMillis();
            if (q != null && now - q.since > 120_000) { questions.remove(phone); q = null; }
            if (q == null) {
                // One question at a time, so that nobody can cover the screen with them.
                for (Question other : questions.values()) if (other.answer == null && now - other.since < 120_000) return Link.message("state", "wait");
                q = new Question();
                q.name = name.isEmpty() ? "Téléphone" : name;
                q.code = code;
                q.since = now;
                questions.put(phone, q);
                ask = true;
            } else if (!q.code.equals(code)) {
                return Link.message("state", "wait"); // a new attempt has to wait for the end of the first
            } else if (q.answer != null) {
                boolean yes = q.answer;
                if (!yes) return Link.message("state", "no");
                questions.remove(phone);
                byte[] r = new byte[24];
                new SecureRandom().nextBytes(r);
                StringBuilder b = new StringBuilder();
                for (byte x : r) b.append(String.format("%02x", x & 255));
                host.accepted(phone, q.name, b.toString());
                return Link.message("state", "ok", "token", b.toString());
            }
        }
        if (ask) host.ask(phone, name.isEmpty() ? "Téléphone" : name, code);
        return Link.message("state", "wait");
    }

    private void receive(Socket s, InputStream in, OutputStream out, JSONObject o, String phone) throws IOException {
        String key = o.optString("key"), ext = o.optString("ext");
        long size = o.optLong("size", -1);
        if (!key.matches("[0-9a-f]{16,64}") || !ext.matches("mp4|mkv|ts|avi") || size <= 0) throw new IOException("Demande inconnue");
        String id = phone.substring(0, 16) + key;
        // The phone comes back after a cut that this side has not noticed yet: the old connection gives way.
        Socket old = running.put(id, s);
        if (old != null) close(old);
        synchronized (id.intern()) {
            transfers.incrementAndGet();
            try {
                File waiting = new File(host.folder(), ".reception");
                clean(waiting);
                File dir = new File(waiting, id), f = new File(dir, "video-000." + ext);
                if (!dir.isDirectory() && !dir.mkdirs()) { Link.write(out, Link.message("state", "error", "message", "La TV ne peut pas écrire sur son stockage")); return; }
                if (f.length() > size) f.delete();
                long have = f.length();
                if (dir.getUsableSpace() < size - have + MARGIN) { Link.write(out, Link.message("state", "error", "message", "Pas assez de place sur la TV : il faut " + Text.size(size - have + MARGIN))); return; }
                String title = text(o, "title", 200);
                if (have == 0) host.started(title, text(o, "from", 40));
                Link.write(out, Link.message("state", "go", "offset", have));
                String problem = store(in, f, have, size);
                if (problem != null) { Link.write(out, Link.message("state", "error", "message", problem)); return; }
                Received r = new Received();
                r.dir = dir;
                r.title = title.isEmpty() ? "Enregistrement" : title;
                r.logo = text(o, "logo", 500).matches("https?://\\S+") ? text(o, "logo", 500) : "";
                r.from = text(o, "from", 40);
                r.started = Math.max(0, o.optLong("started"));
                r.durationMs = Math.max(0, o.optLong("duration"));
                r.size = size;
                try { host.received(r); } catch (IOException e) { Link.write(out, Link.message("state", "error", "message", "Rangement impossible sur la TV")); return; }
                Link.write(out, Link.message("state", "done"));
            } finally {
                transfers.decrementAndGet();
                running.remove(id, s);
            }
        }
    }

    /** Null when everything arrived. Throws when the connection broke: the part received stays for later. */
    private static String store(InputStream in, File f, long have, long size) throws IOException {
        byte[] b = new byte[1 << 16];
        long pending = 0;
        try (FileOutputStream out = new FileOutputStream(f, true)) {
            while (have < size) {
                int n = in.read(b, 0, (int) Math.min(b.length, size - have));
                if (n < 0) throw new IOException("Connexion coupée");
                try {
                    out.write(b, 0, n);
                    if ((pending += n) >= 8_000_000) { out.getFD().sync(); pending = 0; }
                } catch (IOException e) {
                    return size > 4_000_000_000L && have > 4_000_000_000L ? "Le support de la TV est en FAT32, limité à 4 Go par fichier : formate-le en exFAT" : "Écriture impossible sur la TV";
                }
                have += n;
            }
        }
        return null;
    }

    /** Transfers given up for a week. */
    private static void clean(File waiting) {
        File[] l = waiting.listFiles();
        if (l == null) return;
        for (File d : l) {
            long last = d.lastModified();
            File[] fs = d.listFiles();
            if (fs != null) for (File f : fs) last = Math.max(last, f.lastModified());
            if (System.currentTimeMillis() - last < WEEK) continue;
            if (fs != null) for (File f : fs) f.delete();
            d.delete();
        }
    }
}
