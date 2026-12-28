package fr.moniptv.core;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.json.JSONException;
import org.json.JSONObject;

/** The phone side: finds the TV, introduces itself, sends files and resumes after a cut. */
public final class Sender {
    public static final class Tv { public String name, address; public int port; }

    /** The TV no longer knows this phone: it has to be accepted again. */
    public static final class Unknown extends IOException {
        Unknown() { super("La TV ne reconnaît plus ce téléphone"); }
    }

    private static final class Refused extends IOException {
        Refused(String s) { super(s); }
    }

    public interface Progress {
        void sent(long bytes, long total);
        boolean cancelled();
    }

    public static final class Item {
        public File file;
        public String title = "", logo = "", key = "";
        public long started, durationMs;
    }

    private final Tv tv;
    private final String id, name;
    private String token;

    public Sender(Tv tv, String id, String name, String token) {
        this.tv = tv;
        this.id = id;
        this.name = name;
        this.token = token == null ? "" : token;
    }

    // ---- Search ----

    /** Asks the whole network, then tries each address when nobody answers (some routers block such questions). */
    public static List<Tv> search() {
        List<InetAddress> everyone = new ArrayList<>(), mine = new ArrayList<>();
        try {
            everyone.add(InetAddress.getByName("255.255.255.255"));
            for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!n.isUp() || n.isLoopback() || n.isPointToPoint()) continue;
                for (InterfaceAddress a : n.getInterfaceAddresses()) if (a.getAddress() instanceof Inet4Address && a.getAddress().isSiteLocalAddress()) {
                    mine.add(a.getAddress());
                    if (a.getBroadcast() != null) everyone.add(a.getBroadcast());
                }
            }
        } catch (IOException e) { /* answered below by an empty list */ }
        List<Tv> l = ask(everyone, Link.SEARCH_PORT);
        return l.isEmpty() ? knock(mine) : l;
    }

    static List<Tv> ask(List<InetAddress> to, int port) {
        Map<String, Tv> found = new LinkedHashMap<>();
        try (DatagramSocket s = new DatagramSocket()) {
            s.setBroadcast(true);
            byte[] q = Link.SEARCH.getBytes(StandardCharsets.UTF_8), b = new byte[2048];
            for (int turn = 0; turn < 3; turn++) {
                for (InetAddress a : to) try { s.send(new DatagramPacket(q, q.length, a, port)); } catch (IOException e) { /* network without broadcast */ }
                long end = System.currentTimeMillis() + 600;
                while (true) {
                    int left = (int) (end - System.currentTimeMillis());
                    if (left <= 0) break;
                    s.setSoTimeout(left);
                    try {
                        DatagramPacket p = new DatagramPacket(b, b.length);
                        s.receive(p);
                        Tv t = tv(new JSONObject(new String(p.getData(), 0, p.getLength(), StandardCharsets.UTF_8)), p.getAddress().getHostAddress());
                        if (t != null) found.put(t.address, t);
                    } catch (SocketTimeoutException e) { break; } catch (JSONException e) { /* something else on this port */ }
                }
            }
        } catch (IOException e) { /* no network */ }
        return new ArrayList<>(found.values());
    }

    private static Tv tv(JSONObject o, String address) {
        int port = o.optInt("port");
        if (!o.optString("app").equals("moniptv") || port <= 0 || port > 65535) return null;
        Tv t = new Tv();
        String n = o.optString("name").trim();
        t.name = n.isEmpty() ? "TV" : n.length() > 40 ? n.substring(0, 40) : n;
        t.address = address;
        t.port = port;
        return t;
    }

    private static List<Tv> knock(List<InetAddress> mine) {
        List<Tv> found = Collections.synchronizedList(new ArrayList<Tv>());
        ExecutorService pool = Executors.newFixedThreadPool(48);
        for (InetAddress a : mine) {
            String own = a.getHostAddress(), net = own.substring(0, own.lastIndexOf('.') + 1);
            for (int i = 1; i < 255; i++) {
                String other = net + i;
                if (!other.equals(own)) pool.execute(() -> { Tv t = at(other, Link.PORT, 500); if (t != null) found.add(t); });
            }
        }
        pool.shutdown();
        try { pool.awaitTermination(8, TimeUnit.SECONDS); } catch (InterruptedException e) { pool.shutdownNow(); }
        return new ArrayList<>(found);
    }

    /** "192.168.1.20" typed by hand. Null when no TV answers there. */
    public static Tv at(String address, int timeout) { return at(address, Link.PORT, timeout); }

    static Tv at(String address, int port, int timeout) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress(address, port), timeout);
            s.setSoTimeout(3000);
            Link.write(s.getOutputStream(), Link.message("op", "who"));
            return tv(Link.read(new BufferedInputStream(s.getInputStream())), address);
        } catch (IOException | RuntimeException e) { return null; }
    }

    // ---- Introduction ----

    private Socket connect() throws IOException {
        Socket s = new Socket();
        try {
            s.connect(new InetSocketAddress(tv.address, tv.port), 5000);
            s.setSoTimeout(60000);
            return s;
        } catch (IOException e) {
            s.close();
            throw e;
        }
    }

    /** Waits until the person has answered on the TV. Returns the secret to keep for next time. */
    public String introduce(String code, Progress p) throws IOException {
        long end = System.currentTimeMillis() + 110_000;
        while (!p.cancelled()) {
            JSONObject r;
            try (Socket s = connect()) {
                Link.write(s.getOutputStream(), Link.message("op", "hello", "id", id, "name", name, "code", code, "token", token));
                r = Link.read(new BufferedInputStream(s.getInputStream()));
            }
            String state = r.optString("state");
            if (state.equals("ok")) return token = r.optString("token");
            if (state.equals("no")) throw new IOException("Demande refusée sur la TV");
            if (System.currentTimeMillis() > end) throw new IOException("Pas de réponse sur la TV");
            sleep(1000);
        }
        throw new IOException("Envoi annulé");
    }

    private static void sleep(long ms) throws IOException {
        try { Thread.sleep(ms); } catch (InterruptedException e) { throw new IOException("Envoi annulé"); }
    }

    // ---- Files ----

    /** Tries again after a cut, from where the TV stopped. */
    public void send(Item i, Progress p) throws IOException {
        long size = i.file.length(), best = -1;
        int failures = 0;
        while (true) {
            long[] at = {0};
            try {
                once(i, size, at, p);
                return;
            } catch (Unknown | Refused e) {
                throw e;
            } catch (IOException e) {
                if (p.cancelled()) throw new IOException("Envoi annulé");
                if (at[0] > best) { best = at[0]; failures = 0; }
                if (++failures > 6) throw new IOException("TV injoignable. Garde l'application ouverte sur la TV, puis relance : l'envoi reprendra où il s'est arrêté.");
                sleep(Math.min(5000, failures * 1000L));
            }
        }
    }

    private void once(Item i, long size, long[] at, Progress p) throws IOException {
        try (Socket s = connect(); RandomAccessFile f = new RandomAccessFile(i.file, "r")) {
            String n = i.file.getName();
            InputStream in = new BufferedInputStream(s.getInputStream());
            OutputStream out = s.getOutputStream();
            Link.write(out, Link.message("op", "send", "id", id, "token", token, "key", i.key, "title", i.title, "logo", i.logo, "from", name, "started", i.started, "duration", i.durationMs,
                    "size", size, "ext", n.substring(n.lastIndexOf('.') + 1)));
            JSONObject r = Link.read(in);
            check(r);
            long done = r.optLong("offset");
            if (!r.optString("state").equals("go") || done < 0 || done > size) throw new Refused("Réponse inattendue de la TV");
            f.seek(done);
            byte[] b = new byte[1 << 16];
            at[0] = done;
            try {
                while (done < size) {
                    if (p.cancelled()) throw new IOException("Envoi annulé");
                    int k = f.read(b, 0, (int) Math.min(b.length, size - done));
                    if (k < 0) throw new Refused("L'enregistrement a changé pendant l'envoi");
                    out.write(b, 0, k);
                    done += k;
                    at[0] = done;
                    p.sent(done, size);
                }
                out.flush();
            } catch (SocketException e) {
                // The TV may have said why before closing, a full drive for instance.
                try { s.setSoTimeout(2000); check(Link.read(in)); } catch (Refused | Unknown x) { throw x; } catch (IOException x) { throw e; }
                throw e;
            }
            r = Link.read(in);
            check(r);
            if (!r.optString("state").equals("done")) throw new IOException("Réponse inattendue");
        }
    }

    private static void check(JSONObject r) throws IOException {
        String s = r.optString("state");
        if (s.equals("unknown")) throw new Unknown();
        if (s.equals("error")) throw new Refused(r.optString("message", "La TV a refusé l'envoi"));
    }
}
