package fr.moniptv.core;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.*;
import java.nio.file.Files;
import java.util.*;

/** Pause, cuts and crashes during a download: the result must be the same as without them, byte for byte. */
public class ResumeTest {
    static final int PIECES = 40, SIZE = 188 * 600;
    static final byte[] film = random(3_000_000, 1), other = random(3_000_000, 2), mp4 = mp4(film), otherMp4 = mp4(other);
    static final byte[][] video = new byte[PIECES][], audio = new byte[PIECES][];
    static volatile boolean down, noRange, page, changed, soundDown;
    static volatile long dropAt = -1;
    static volatile int gone = -1, wrong;
    static int number;
    static File root;
    static String base;

    static byte[] random(int n, int seed) {
        byte[] b = new byte[n];
        new Random(seed).nextBytes(b);
        for (int i = 0; i < n; i += 188) b[i] = 0x47;
        return b;
    }

    static byte[] mp4(byte[] ts) {
        byte[] b = ts.clone();
        System.arraycopy(new byte[] {0, 0, 0, 24, 'f', 't', 'y', 'p'}, 0, b, 0, 8);
        return b;
    }

    static void serve(HttpExchange x) throws IOException {
        String p = x.getRequestURI().getPath();
        if (down || soundDown && p.contains("/a")) { x.close(); return; }
        String basic = x.getRequestHeaders().getFirst("Authorization");
        if (!"Basic dTpw".equals(basic)) { wrong++; x.sendResponseHeaders(401, -1); x.close(); return; }
        byte[] d;
        if (page) { x.getResponseHeaders().set("Content-Type", "text/html"); d = "<html>Trop d'appareils</html>".getBytes(); }
        else if (p.equals("/film.ts")) d = changed ? other : film;
        else if (p.equals("/film.mp4")) d = changed ? otherMp4 : mp4;
        else if (p.equals("/master.m3u8")) d = "#EXTM3U\n#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a\",NAME=\"x\",DEFAULT=YES,URI=\"a.m3u8\"\n#EXT-X-STREAM-INF:BANDWIDTH=1000,AUDIO=\"a\"\nv.m3u8\n".getBytes();
        else if (p.endsWith(".m3u8")) {
            StringBuilder b = new StringBuilder("#EXTM3U\n#EXT-X-TARGETDURATION:6\n");
            for (int i = 0; i < PIECES; i++) b.append("#EXTINF:").append(changed ? 3 : 4 + i % 3).append(".04,\n").append(p.charAt(1)).append(i).append(".ts\n");
            d = b.append("#EXT-X-ENDLIST\n").toString().getBytes();
        } else {
            int i = Integer.parseInt(p.substring(2, p.length() - 3));
            if (i == gone && p.startsWith("/v")) { x.sendResponseHeaders(404, -1); x.close(); return; }
            d = (p.startsWith("/v") ? video : audio)[i];
        }
        String r = x.getRequestHeaders().getFirst("Range");
        int from = r == null || noRange || page ? 0 : Integer.parseInt(r.substring(6, r.indexOf('-')));
        if (from > 0) x.getResponseHeaders().set("Content-Range", "bytes " + from + "-" + (d.length - 1) + "/" + d.length);
        x.sendResponseHeaders(from > 0 || r != null && !noRange && !page ? 206 : 200, d.length - from);
        OutputStream o = x.getResponseBody();
        try {
            for (int i = from; i < d.length; i += 20_000) {
                if (down) { x.close(); return; }
                if (dropAt >= 0 && i > dropAt) { dropAt = -1; x.close(); return; }
                o.write(d, i, Math.min(20_000, d.length - i));
                o.flush();
                Thread.sleep(8); // otherwise the system holds the whole film before the cut
            }
            o.close();
        } catch (IOException | InterruptedException e) { x.close(); }
    }

    static StreamRecorder recorder(String path, File dir, long speed) throws Exception {
        return new StreamRecorder(base + path, null, null, Auth.of(new URL(base), "u", "p"), dir, 0, speed > 0 ? () -> speed : null, 1080);
    }

    static Thread start(StreamRecorder r) { Thread t = new Thread(r); t.start(); return t; }

    static void reach(StreamRecorder r, long bytes) throws Exception {
        for (int i = 0; i < 1500 && r.bytes() < bytes && !r.isFinished(); i++) Thread.sleep(10);
        if (r.bytes() < bytes) throw new AssertionError("jamais arrivé à " + bytes + " : " + r.bytes() + " " + r.error());
    }

    static Unfinished note(StreamRecorder r, boolean clean) throws Exception {
        Unfinished u = new Unfinished();
        u.url = base;
        u.expected = r.expected();
        u.totalMs = r.totalMs();
        u.clean = clean;
        u.auth = Auth.of(new URL(base), "u", "p");
        File f = new File(root, "note/x.properties");
        u.save(f);
        return Unfinished.read(f);
    }

    static void check(String what, boolean ok) {
        System.out.println((ok ? "ok     " : "ECHEC  ") + what);
        if (!ok) throw new AssertionError(what);
    }

    static byte[] join(byte[][] l) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        for (byte[] x : l) b.write(x);
        return b.toByteArray();
    }

    static byte[] read(File d, String n) throws IOException { return Files.readAllBytes(new File(d, n).toPath()); }

    static boolean whole(String path, File d) throws IOException {
        if (path.startsWith("film")) return Arrays.equals(path.endsWith("mp4") ? mp4 : film, read(d, "video-001." + path.substring(5)));
        String v = new String(read(d, "video.m3u8")), a = new String(read(d, "audio.m3u8"));
        return Arrays.equals(join(video), read(d, "video-001.ts")) && Arrays.equals(join(audio), read(d, "audio-001.ts"))
                && v.split("#EXTINF").length == PIECES + 1 && v.split("ENDLIST").length == 2 && v.endsWith("#EXT-X-ENDLIST\n") && !v.contains("DISCONTINUITY") && a.split("#EXTINF").length == PIECES + 1;
    }

    static byte[] joined(File first) throws IOException {
        try (Pieces.Reader in = new Pieces.Reader(first)) {
            byte[] b = new byte[(int) in.length()];
            in.readFully(b);
            return b;
        }
    }

    static void pieces() throws Exception {
        List<String> m = Arrays.asList("/dev/fuse /storage/1234-ABCD fuse rw 0 0", "/dev/block/vold/public:8,1 /mnt/media_rw/1234-ABCD vfat rw 0 0", "/dev/block/vold/public:8,2 /mnt/media_rw/9999-0000 exfat rw 0 0");
        check("genre de support", Pieces.limit("1234-ABCD", m) == Pieces.SAFE && Pieces.limit("9999-0000", m) == 0 && Pieces.limit("7777-7777", m) == Pieces.SAFE && Pieces.limit("01D9A2B3C4D5E6F7", m) == 0);
        File f = new File(dir(), "video-001.mkv");
        f.getParentFile().mkdirs();
        try (Pieces.Writer w = new Pieces.Writer(f, 0, 100_000)) { for (int i = 0; i < 3_000_000; i += 7000) w.write(film, i, Math.min(7000, 3_000_000 - i)); }
        try (Pieces.Reader in = new Pieces.Reader(f)) {
            Random x = new Random(3);
            boolean same = in.length() == film.length;
            for (int i = 0; i < 500; i++) {
                int at = x.nextInt(film.length), n = Math.min(x.nextInt(250_000) + 1, film.length - at);
                byte[] b = new byte[n];
                in.seek(at);
                in.readFully(b);
                same &= Arrays.equals(b, Arrays.copyOfRange(film, at, at + n));
            }
            in.seek(film.length);
            check("lecture à travers les morceaux", same && in.read(new byte[9], 0, 9) == -1);
        }
        check("noms", Pieces.isNext(new File("video-001.mkv.002")) && !Pieces.isNext(new File("video-002.mkv")) && !Pieces.isNext(new File("info.properties")) && !Pieces.isNext(new File("compressed.mp4")));
    }

    static File dir() { return new File(root, "d" + number++); }

    public static void main(String[] args) {
        try { test(args); } catch (Throwable e) {
            System.out.println("ECHEC " + e);
            e.printStackTrace();
            System.exit(1);
        }
    }

    static void test(String[] args) throws Exception {
        root = new File(args[0]);
        for (int i = 0; i < PIECES; i++) { video[i] = random(SIZE, 100 + i); audio[i] = random(SIZE / 6, 900 + i); }
        HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        s.setExecutor(java.util.concurrent.Executors.newCachedThreadPool(r -> { Thread t = new Thread(r); t.setDaemon(true); return t; }));
        s.createContext("/", ResumeTest::serve);
        s.start();
        base = "http://127.0.0.1:" + s.getAddress().getPort() + "/";
        StreamRecorder.retryMs = 50;
        StreamRecorder.longRetryMs = 100;
        StreamRecorder.giveUpMs = 400;
        StreamRecorder.waitMs = 20_000;
        StreamRecorder.rollback = 700_000;

        for (String path : new String[] {"film.mp4", "film.ts", "master.m3u8"}) {
            boolean hls = path.startsWith("m");
            // Pause twice, then finish.
            File d = dir();
            StreamRecorder r = recorder(path, d, 1_500_000);
            boolean[] known = {false};
            r.onKnown(() -> known[0] = true);
            Thread t = start(r);
            reach(r, 1_000_000);
            r.stop();
            t.join(5000);
            check(path + " : pause", r.isFinished() && !r.isComplete() && r.error() == null && known[0] && r.percent() > 0 && r.percent() < 60);
            long before = r.bytes();
            int percent = r.percent();
            StreamRecorder r2 = recorder(path, d, 1_500_000);
            r2.resume(note(r, true), before, r.durationMs());
            check(path + " : avancement gardé", r2.percent() == percent && r2.bytes() == before);
            t = start(r2);
            reach(r2, 1_800_000);
            r2.stop();
            t.join(5000);
            StreamRecorder r3 = recorder(path, d, 0);
            r3.resume(note(r2, true), r2.bytes(), r2.durationMs());
            r3.run();
            check(path + " : identique après deux pauses", r3.isComplete() && r3.error() == null && r3.percent() == 100 && whole(path, d));

            // Everything is there already.
            StreamRecorder r4 = recorder(path, d, 0);
            r4.resume(note(r3, true), r3.bytes(), r3.durationMs());
            r4.run();
            check(path + " : reprise d'un film complet", r4.isComplete() && whole(path, d));

            // The network goes away for longer than the first patience.
            d = dir();
            r = recorder(path, d, 4_000_000);
            t = start(r);
            reach(r, 1_000_000);
            down = true;
            Thread.sleep(1500);
            check(path + " : attend pendant la coupure", !r.isFinished() && r.bytes() >= 900_000);
            down = false;
            t.join(20_000);
            check(path + " : identique après une coupure", r.isComplete() && r.error() == null && whole(path, d));

            // The app is killed: the end of the files is damaged.
            d = dir();
            r = recorder(path, d, 2_000_000);
            t = start(r);
            reach(r, 1_500_000);
            r.stop();
            t.join(5000);
            for (File f : d.listFiles()) if (f.getName().matches("(video|audio)-.*")) try (RandomAccessFile a = new RandomAccessFile(f, "rw")) {
                long n = Math.min(500_000, a.length());
                a.seek(a.length() - n);
                a.write(new byte[(int) n]);
            } else if (f.getName().equals("video.m3u8")) try (RandomAccessFile a = new RandomAccessFile(f, "rw")) { a.setLength(a.length() - 40); }
            r2 = recorder(path, d, 0);
            r2.resume(note(r, false), r.bytes(), r.durationMs());
            down = true; // and the network is not there yet
            t = start(r2);
            Thread.sleep(900);
            check(path + " : fin abîmée pas encore réparée", !r2.isFinished() && (!hls || !r2.isClean()));
            down = false;
            t.join(20_000);
            check(path + " : identique après un arrêt brutal", r2.isComplete() && whole(path, d));

            // Another film at the same address.
            d = dir();
            r = recorder(path, d, 2_000_000);
            t = start(r);
            reach(r, 1_000_000);
            r.stop();
            t.join(5000);
            changed = true;
            r2 = recorder(path, d, 0);
            r2.resume(note(r, true), r.bytes(), r.durationMs());
            r2.run();
            changed = false;
            check(path + " : refuse un autre film, garde le début", !r2.isComplete() && r2.error() != null && r2.error().contains("reprise impossible") && r2.bytes() > 900_000);

            // A web page for a while (too many devices), then the film again.
            page = true;
            r2 = recorder(path, d, 0);
            r2.resume(note(r, true), r.bytes(), r.durationMs());
            t = start(r2);
            Thread.sleep(700);
            check(path + " : attend quand le serveur refuse", !r2.isFinished());
            page = false;
            t.join(20_000);
            check(path + " : identique après un refus du serveur", r2.isComplete() && whole(path, d));

            // Stopping while waiting is immediate and keeps the count.
            d = dir();
            r = recorder(path, d, 2_000_000);
            t = start(r);
            reach(r, 1_000_000);
            down = true;
            Thread.sleep(900);
            r.stop();
            t.join(1500);
            down = false;
            check(path + " : pause pendant une coupure", r.isFinished() && !r.isComplete() && r.bytes() > 800_000);
        }

        // A server that cannot send a part of a file, and one that drops the connection.
        noRange = true;
        dropAt = 1_200_000;
        File d = dir();
        StreamRecorder r = recorder("film.mp4", d, 0);
        r.run();
        noRange = false;
        check("serveur sans reprise : identique", r.isComplete() && whole("film.mp4", d));

        // Only the sound is cut.
        d = dir();
        r = recorder("master.m3u8", d, 6_000_000);
        Thread t = start(r);
        reach(r, 1_000_000);
        soundDown = true;
        Thread.sleep(1500);
        soundDown = false;
        t.join(20_000);
        check("coupure du son seul : identique", r.isComplete() && whole("master.m3u8", d));

        // One piece that the server does not have: skipped, the rest is kept.
        gone = 7;
        StreamRecorder.giveUpMs = 20_000; // four tries at each piece take longer than the short delay used above
        d = dir();
        r = recorder("master.m3u8", d, 0);
        r.run();
        gone = -1;
        StreamRecorder.giveUpMs = 400;
        String v = new String(read(d, "video.m3u8"));
        check("morceau absent du serveur : sauté", r.isComplete() && v.split("#EXTINF").length == PIECES && v.contains("DISCONTINUITY"));

        // First start from the queue: nothing on the drive yet.
        page = true;
        d = dir();
        StreamRecorder q = recorder("film.mp4", d, 0);
        Unfinished none = new Unfinished();
        none.clean = true;
        q.resume(none, 0, 0);
        t = start(q);
        Thread.sleep(600);
        check("file : attend un serveur occupé", !q.isFinished());
        page = false;
        t.join(20_000);
        check("file : puis télécharge", q.isComplete() && whole("film.mp4", d));
        q = recorder("master.m3u8", d = dir(), 0);
        q.resume(none, 0, 0);
        q.run();
        check("file : film en morceaux", q.isComplete() && whole("master.m3u8", d));

        // A drive that refuses "sync": nothing is wrong with the file.
        Disk.refuses = true;
        for (String path : new String[] {"film.mp4", "master.m3u8"}) {
            r = recorder(path, d = dir(), 0);
            r.run();
            check(path + " : stockage qui refuse la synchronisation", r.isComplete() && r.error() == null && !r.isDriveError() && whole(path, d));
        }
        Disk.refuses = false;

        StreamRecorder r2;
        // FAT32: no file of 4 GB. The sizes are smaller here.
        for (String path : new String[] {"film.mp4", "film.ts"}) {
            byte[] want = path.endsWith("mp4") ? mp4 : film;
            r = recorder(path, d = dir(), 0);
            r.limit(1_000_000);
            r.run();
            File one = new File(d, "video-001." + path.substring(5));
            check(path + " : découpé", r.isComplete() && Pieces.of(one).size() >= 3 && one.length() <= 1_000_000 && Arrays.equals(want, joined(one)));

            // Paused, killed inside the second piece: what is dropped reaches back into the first.
            r = recorder(path, d = dir(), 2_000_000);
            r.limit(1_000_000);
            t = start(r);
            reach(r, 1_300_000);
            r.stop();
            t.join(5000);
            one = new File(d, "video-001." + path.substring(5));
            check(path + " : deux morceaux", Pieces.of(one).size() == 2);
            r2 = recorder(path, d, 0);
            r2.limit(1_000_000);
            r2.resume(note(r, false), r.bytes(), r.durationMs());
            r2.run();
            check(path + " : découpé, repris après un arrêt brutal", r2.isComplete() && Arrays.equals(want, joined(one)));

            // Stuck at the limit with an earlier version, in a single file that is already too long.
            r = recorder(path, d = dir(), 2_000_000);
            t = start(r);
            reach(r, 1_900_000);
            r.stop();
            t.join(5000);
            one = new File(d, "video-001." + path.substring(5));
            r2 = recorder(path, d, 0);
            r2.limit(1_000_000);
            r2.resume(note(r, false), r.bytes(), r.durationMs());
            r2.run();
            check(path + " : film bloqué à la limite, repris", r2.isComplete() && Pieces.of(one).size() > 1 && one.length() > 1_000_000 && Arrays.equals(want, joined(one)));
        }
        pieces();

        // No answer for good.
        StreamRecorder.waitMs = 600;
        d = dir();
        r = recorder("film.mp4", d, 2_000_000);
        t = start(r);
        reach(r, 1_000_000);
        down = true;
        t.join(8000);
        down = false;
        check("abandon après l'attente, sans perdre le début", r.isFinished() && !r.isComplete() && !r.isFatal() && r.error() != null && new File(d, "video-001.mp4").length() == r.bytes());
        StreamRecorder never = recorder("rien/film.mp4", dir(), 0);
        page = true;
        never.run();
        page = false;
        check("page web au premier essai : refus tout de suite", never.isFatal());
        check("mot de passe envoyé à chaque reprise", wrong == 0);
        s.stop(0);
        System.out.println("pause et reprise : tests OK");
        System.exit(0);
    }
}
