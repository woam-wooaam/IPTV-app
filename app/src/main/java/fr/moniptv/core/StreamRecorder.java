package fr.moniptv.core;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Saves a stream into a folder without re-encoding it.
 *
 * HLS: media bytes go to video-001.ts (or .mp4) and, when the stream has separate sound, audio-001.*.
 * index.m3u8 describes them, so playback stays in sync and can seek even after a cut.
 * Anything else (MPEG-TS over HTTP, MP4, MKV): the bytes are copied to video-001.*.
 *
 * Films can be taken up again, by a second recorder on the same folder or by this one after a cut:
 * what is on the drive is the only record of how far it went.
 */
public final class StreamRecorder implements Runnable {
    public static final class UnsupportedStream extends IOException {
        UnsupportedStream(String m) { super(m); }
    }

    /** The server now sends something else: continuing would mix two films. */
    private static final class Changed extends IOException {
        Changed() { super("Le fichier du serveur n'est plus le même : reprise impossible"); }
    }

    /** FAT32 drives refuse files of 4 GB and more. */
    private static final long MAX_FILE = 3_900_000_000L;
    private static final long MIN_FREE = 200_000_000L;
    // Not final: the tests shorten them.
    static long giveUpMs = 120_000, liveGiveUpMs = 600_000, waitMs = 1_800_000, firstWaitMs = 300_000, retryMs = 2000, longRetryMs = 15_000;
    /** After a power cut, the end of the file may never have reached the drive: this much is fetched again. */
    static long rollback = 2 * 8_000_000;
    /** Bytes fetched twice when a file is taken up again, to make sure that both ends match. */
    private static final int OVERLAP = 65_536;
    /** Written data is pushed to the drive in small steps: large bursts freeze TV boxes. */
    private static final long SYNC_EVERY = 8_000_000;

    private final String url;
    private final Http http;
    private final File dir;
    private final long maxMs;
    private final Speed speed;
    private final int maxHeight;
    private final AtomicLong bytes = new AtomicLong();
    private volatile boolean stop;
    private volatile long mediaMs;
    private volatile long expected = -1;
    private volatile double totalMs;
    private volatile IOException sideError;
    private volatile String error;
    private volatile boolean finished, complete, fatal, driveError;
    private volatile long lastData = System.currentTimeMillis();
    private final long startedAt = System.currentTimeMillis();
    private final Set<HttpURLConnection> connections = Collections.synchronizedSet(new HashSet<>());
    private volatile boolean resume, clean = true;
    /** Tracks whose files were repaired or started by this recorder. */
    private final Set<String> closed = Collections.synchronizedSet(new HashSet<>());
    private volatile int tracks = 1;
    private Runnable known;

    /** maxMs &lt;= 0: until stop() is called or the content ends. */
    public StreamRecorder(String url, String userAgent, String referrer, Auth auth, File dir, long maxMs) { this(url, userAgent, referrer, auth, dir, maxMs, null, 1080); }

    /** Asked again and again, so that the speed can follow what the device is doing. */
    public interface Speed {
        /** Limit for films, in bytes per second; 0 for none. */
        long now();
    }

    /** speed: null for no limit. maxHeight: picture chosen when the stream offers several. */
    public StreamRecorder(String url, String userAgent, String referrer, Auth auth, File dir, long maxMs, Speed speed, int maxHeight) {
        this.speed = speed;
        this.maxHeight = maxHeight;
        this.url = url;
        this.http = new Http(userAgent, referrer, auth);
        this.dir = dir;
        this.maxMs = maxMs;
    }

    /** To call before run(): continues what the folder holds, which may be nothing yet. Then waits for a server that does not answer. bytes and mediaMs are shown until the server answers. */
    public void resume(Unfinished u, long bytes, long mediaMs) {
        resume = true;
        expected = u.expected;
        totalMs = u.totalMs;
        clean = u.clean;
        this.bytes.set(bytes);
        this.mediaMs = u.totalMs > 0 ? mediaMs : 0;
    }

    /** To call before run(). Runs once, on the recorder's thread, when the content turns out to be a film: it can be paused. */
    public void onKnown(Runnable r) { known = r; }

    public void stop() {
        stop = true;
        // A connection may block in read(); closing it from another thread frees it.
        new Thread(() -> {
            HttpURLConnection[] l;
            synchronized (connections) { l = connections.toArray(new HttpURLConnection[0]); }
            for (HttpURLConnection c : l) c.disconnect();
        }).start();
    }

    private HttpURLConnection connect(String url, long offset, long length) throws IOException {
        HttpURLConnection c = http.open(url, offset, length);
        connections.add(c);
        return c;
    }

    private void close(HttpURLConnection c) {
        connections.remove(c);
        c.disconnect();
    }

    public long bytes() { return bytes.get(); }
    /** Size of the file, or -1 when unknown. */
    public long expected() { return expected; }
    /** Length of the whole film in pieces, or 0. */
    public long totalMs() { return (long) totalMs; }
    public long elapsedMs() { return mediaMs > 0 ? mediaMs : System.currentTimeMillis() - startedAt; }
    /** Length of what was saved, 0 when unknown. */
    public long durationMs() { return mediaMs > 0 ? mediaMs : percent() >= 0 ? 0 : elapsedMs(); }
    /** 0..100, or -1 when the length is unknown (live). */
    public int percent() {
        if (expected > 0) return (int) Math.min(100, bytes.get() * 100 / expected);
        return totalMs > 0 ? complete ? 100 : (int) Math.min(99, mediaMs * 100 / totalMs) : -1;
    }
    public boolean isFinished() { return finished; }
    /** Everything was saved, up to the end of the content. */
    public boolean isComplete() { return complete; }
    /** Trying again would not help. */
    public boolean isFatal() { return fatal; }
    /** What is on the drive can be trusted up to its last byte. */
    public boolean isClean() { return clean && !driveError; }
    /** The drive is full, gone or damaged. */
    public boolean isDriveError() { return driveError; }
    /** Nothing has come for a while. */
    public boolean isWaiting() { return !finished && System.currentTimeMillis() - lastData > 20_000; }
    /** Null when the recording ended normally. What was saved before an error stays usable. */
    public String error() { return error; }

    private void received(long n) {
        bytes.addAndGet(n);
        lastData = System.currentTimeMillis();
    }

    /** A film, not a live stream. */
    private void film() {
        Runnable r = known;
        known = null;
        if (r != null) r.run();
    }

    @Override public void run() {
        long seen = -1, progress = System.currentTimeMillis();
        try {
            if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Impossible de créer le dossier d'enregistrement");
            while (true) {
                try {
                    record();
                    complete = !stop;
                    error = null;
                    return;
                } catch (UnsupportedStream | Changed e) {
                    fatal = e instanceof UnsupportedStream;
                    throw e;
                } catch (DiskException e) {
                    throw e;
                } catch (IOException e) {
                    if (stop) return;
                    if (bytes.get() > seen) { seen = bytes.get(); progress = System.currentTimeMillis(); }
                    // A film waits for the connection to come back. The address is asked again: it may have expired.
                    boolean nothing = bytes.get() == 0;
                    if (percent() < 0 && !resume || System.currentTimeMillis() - progress > (nothing ? firstWaitMs : waitMs)) throw e;
                    if (nothing && e instanceof Http.StatusException && (((Http.StatusException) e).code == 404 || ((Http.StatusException) e).code == 410)) {
                        fatal = true; // the others in the queue must not wait for a film that does not exist
                        throw e;
                    }
                    if (bytes.get() == 0 && !resume) throw e;
                    resume = true;
                    pause(longRetryMs);
                    if (stop) return;
                }
            }
        } catch (IOException | RuntimeException e) {
            driveError = e instanceof DiskException;
            if (!stop || e instanceof DiskException) error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        } finally {
            finished = true;
        }
    }

    private boolean timeUp() { return maxMs > 0 && elapsedMs() >= maxMs; }

    private void checkSpace() throws IOException {
        long free = dir.getUsableSpace();
        if (free > 0 && free < MIN_FREE) throw new DiskException("Espace de stockage presque plein : enregistrement arrêté.");
    }

    /** Slows one download down to the speed limit. */
    private final class Pace {
        private long since = System.nanoTime(), done, last;

        void add(int n, boolean live) {
            long limit = speed == null ? 0 : speed.now();
            if (limit <= 0) return;
            // A live stream that falls behind loses parts: it always gets enough for a 4K channel.
            if (live) limit = Math.max(5_000_000, limit * 2);
            if (limit != last) { last = limit; since = System.nanoTime(); done = 0; }
            done += n;
            long due = done * 1000 / limit, passed = (System.nanoTime() - since) / 1_000_000;
            if (due > passed + 40) pause(due - passed);
            if (passed > due + 1000) { since = System.nanoTime(); done = 0; } // after a slow moment, do not rush to catch up
        }
    }

    /** A file that is pushed to the drive regularly. */
    private static final class Drive {
        final FileOutputStream out;
        private final File file;
        private long pending, size;
        int syncs;

        /** Keeps the first bytes of a file that exists. */
        Drive(File f, long keep) throws DiskException {
            file = f;
            try {
                out = new FileOutputStream(f, keep > 0);
                if (keep > 0) truncate(keep);
            } catch (DiskException e) { throw e; } catch (IOException e) { throw new DiskException(e); }
        }

        void write(byte[] b, int n) throws DiskException {
            try {
                out.write(b, 0, n);
                size += n;
                if ((pending += n) >= SYNC_EVERY) { Disk.sync(out); pending = 0; syncs++; }
            } catch (IOException e) { throw new DiskException(e); }
        }

        void truncate(long to) throws DiskException {
            try {
                out.getChannel().truncate(to);
                out.getChannel().position(to);
                size = to;
            } catch (IOException e) { throw new DiskException(e); }
        }

        void close() throws DiskException {
            Disk.sync(out);
            try { out.close(); } catch (IOException e) { throw new DiskException(e); }
            if (file.length() != size) throw new DiskException("Écriture impossible : fichier incomplet sur ce stockage");
        }
    }

    private void pause(long ms) {
        long end = System.currentTimeMillis() + ms;
        while (!stop && System.currentTimeMillis() < end) {
            try { Thread.sleep(Math.min(200, Math.max(1, end - System.currentTimeMillis()))); } catch (InterruptedException e) { stop = true; }
        }
    }

    private void record() throws IOException {
        if (!dir.isDirectory()) throw new DiskException("Stockage introuvable");
        checkSpace();
        sideError = null;
        if (resume) {
            File f = new File(dir, "video.m3u8").exists() ? null : saved();
            if (f != null) {
                long have = clean ? f.length() : Math.max(0, f.length() - rollback);
                if (have > 0) {
                    copy(null, f, expected, have);
                    return;
                }
            }
        }
        HttpURLConnection c = connect(url, -1, -1);
        try {
            BufferedInputStream in = new BufferedInputStream(c.getInputStream(), 1 << 16);
            in.mark(1024);
            byte[] head = new byte[512];
            int n = 0, r;
            while (n < head.length && (r = in.read(head, n, head.length - n)) > 0) n += r;
            in.reset();
            if (n == 0) throw new IOException("Le flux est vide");
            String text = new String(head, 0, n, StandardCharsets.UTF_8);
            String start = text.replace("\uFEFF", "").trim();
            if (start.startsWith("#EXTM3U")) {
                String body = new String(Http.readAll(in, 20_000_000), StandardCharsets.UTF_8);
                URL base = c.getURL();
                close(c);
                hls(Hls.parse(body, base), base.toString());
            } else if (text.contains("<MPD")) {
                throw new UnsupportedStream("Les flux DASH (.mpd) ne peuvent pas être enregistrés.");
            } else if (start.startsWith("<")) {
                // Servers also answer with a page for a while, for example when too many devices are connected.
                if (resume) throw new IOException("Le serveur a répondu par une page web");
                throw new UnsupportedStream("Ce lien ouvre une page web, pas une vidéo.");
            } else if (resume && new File(dir, "video.m3u8").exists()) {
                throw new Changed();
            } else {
                copy(new Source(c, in), new File(dir, "video-001." + extension(head, n)), length(c), 0);
            }
        } finally { close(c); }
    }

    /** The file of an earlier run, or null. */
    private File saved() {
        File[] l = dir.listFiles();
        if (l != null) for (File f : l) if (f.getName().startsWith("video-001.") && f.length() > 0) return f;
        return null;
    }

    // ---- Direct streams and files ----

    private static String extension(byte[] b, int n) {
        if (n > 188 && b[0] == 0x47 && b[188] == 0x47) return "ts";
        if (n > 8 && b[4] == 'f' && b[5] == 't' && b[6] == 'y' && b[7] == 'p') return "mp4";
        if (n > 4 && (b[0] & 255) == 0x1A && (b[1] & 255) == 0x45) return "mkv";
        if (n > 12 && b[0] == 'R' && b[8] == 'A' && b[9] == 'V' && b[10] == 'I') return "avi";
        return n > 0 && b[0] == 0x47 ? "ts" : "mp4";
    }

    private static final class Source {
        final HttpURLConnection c;
        final InputStream in;

        Source(HttpURLConnection c, InputStream in) {
            this.c = c;
            this.in = in;
        }
    }

    /** from: null to connect at the end of what the file holds. */
    private void copy(Source from, File file, long total, long have) throws IOException {
        boolean live = total < 0 && file.getName().endsWith(".ts") && !resume;
        expected = total;
        bytes.set(have);
        if (total > 0) film();
        if (total > 0 && have >= total) return;
        long lastOk = System.currentTimeMillis(), lastCheck = 0;
        byte[] buf = new byte[1 << 16];
        Drive drive = new Drive(file, have);
        clean = true;
        Pace pace = new Pace();
        IOException why = null;
        try {
            while (true) {
                if (from != null) {
                    boolean end = false;
                    try {
                        int n = 0;
                        while (!stop && !(live && timeUp()) && (n = from.in.read(buf)) > 0) {
                            drive.write(buf, n);
                            pace.add(n, live);
                            received(n);
                            why = null;
                            lastOk = System.currentTimeMillis();
                            if (lastOk - lastCheck > 5000) { checkSpace(); lastCheck = lastOk; }
                        }
                        end = n < 0;
                    } catch (DiskException e) {
                        throw e;
                    } catch (IOException e) {
                        if (stop) return;
                    }
                    close(from.c);
                    from = null;
                    if (stop || live && timeUp() || total > 0 && bytes.get() >= total || !live && total < 0 && end) return;
                    pause(retryMs);
                }
                // The connection dropped: carry on where it stopped (file) or reconnect (live).
                if (stop) return;
                try {
                    if (live) {
                        HttpURLConnection c = connect(url, -1, -1);
                        from = new Source(c, c.getInputStream());
                    } else from = reopen(file, bytes.get(), total);
                } catch (DiskException e) {
                    throw e;
                } catch (IOException e) {
                    why = e;
                    if (System.currentTimeMillis() - lastOk > (live ? liveGiveUpMs : giveUpMs)) throw why instanceof Changed ? why : new IOException("Connexion au flux perdue");
                    pause(retryMs);
                }
            }
        } finally {
            if (from != null) close(from.c);
            drive.close();
        }
    }

    /** Connects at the end of what was saved, and checks that the server still sends the same file. */
    private Source reopen(File file, long have, long total) throws IOException {
        long start = Math.max(0, have - OVERLAP);
        HttpURLConnection c = connect(url, start, -1);
        boolean ok = false;
        try {
            boolean part = c.getResponseCode() == 206;
            String type = c.getContentType(), range = c.getHeaderField("Content-Range");
            if (type != null && type.startsWith("text/")) throw new IOException("Le serveur a répondu par une page web");
            long size = length(c);
            if (total > 0 && size > 0 && (part ? start + size : size) != total) throw new Changed();
            if (part && range != null && !range.replace(" ", "").startsWith("bytes" + start + "-")) throw new IOException("Réponse inattendue du serveur");
            InputStream in = c.getInputStream();
            byte[] b = new byte[1 << 16];
            Pace pace = new Pace();
            // Some servers can only send the whole file: what is already here is read again and dropped.
            for (long left = part ? 0 : start; left > 0;) {
                int n = stop ? -1 : in.read(b, 0, (int) Math.min(b.length, left));
                if (n < 0) throw new IOException("Connexion coupée");
                left -= n;
                lastData = System.currentTimeMillis();
                pace.add(n, false);
            }
            int size2 = (int) (have - start), got = 0;
            byte[] here = new byte[size2], there = new byte[size2];
            while (got < size2) {
                int n = in.read(there, got, size2 - got);
                if (n < 0) throw new IOException("Connexion coupée");
                got += n;
            }
            try (RandomAccessFile f = new RandomAccessFile(file, "r")) {
                f.seek(start);
                f.readFully(here);
            } catch (IOException e) { throw new DiskException(e); }
            if (!Arrays.equals(here, there)) throw new Changed();
            ok = true;
            return new Source(c, in);
        } finally { if (!ok) close(c); }
    }

    private static final class DiskException extends IOException {
        DiskException(IOException e) { super("Écriture impossible : " + e.getMessage(), e); }
        DiskException(String m) { super(m); }
    }

    private static long length(HttpURLConnection c) {
        String l = c.getHeaderField("Content-Length");
        if (l == null) return -1;
        try {
            long v = Long.parseLong(l.trim());
            // Some live servers announce an absurd length.
            return v > 0 && v < 200_000_000_000L ? v : -1;
        } catch (NumberFormatException e) { return -1; }
    }

    // ---- HLS ----

    private void hls(Hls first, String finalUrl) throws IOException {
        String media = finalUrl, audio = null;
        Hls.Variant v = first.best(maxHeight);
        if (v != null) { media = v.url; audio = v.audioUrl; first = null; }
        if (audio != null && audio.equals(media)) audio = null;
        StringBuilder m = new StringBuilder("#EXTM3U\n#EXT-X-VERSION:7\n");
        if (audio != null) m.append("#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a\",NAME=\"Audio\",DEFAULT=YES,AUTOSELECT=YES,URI=\"audio.m3u8\"\n");
        m.append("#EXT-X-STREAM-INF:BANDWIDTH=").append(v != null && v.bandwidth > 0 ? v.bandwidth : 3000000);
        if (audio != null) m.append(",AUDIO=\"a\"");
        m.append("\nvideo.m3u8\n");
        try (OutputStream o = new FileOutputStream(new File(dir, "index.m3u8"))) { o.write(m.toString().getBytes(StandardCharsets.UTF_8)); }

        tracks = audio == null ? 1 : 2;
        bytes.set(0); // the tracks add what they find on the drive
        Track video = new Track("video", media, first, true);
        if (audio == null) { video.run(); return; }
        Track sound = new Track("audio", audio, null, false);
        Thread t = new Thread(() -> {
            try { sound.run(); } catch (IOException | RuntimeException e) {
                sideError = e instanceof IOException ? (IOException) e : new IOException(e);
            }
        }, "rec-audio");
        t.setPriority(4);
        t.start();
        try {
            video.run();
        } finally {
            sound.until = video.recorded;
            sound.closing = true;
            try {
                // The sound of a film may be behind: it gives up by itself when the connection is lost.
                if (totalMs > 0) t.join(); else t.join(30000);
            } catch (InterruptedException ignored) { }
            if (t.isAlive()) { stop = true; }
        }
        if (sideError != null && !stop) throw new IOException("Son interrompu : " + sideError.getMessage());
    }

    /** Comment in our own index: number of the piece on the server. Players ignore it. */
    private static final String SEQ = "#MONIPTV-SEQ:";

    /** One rendition: follows its playlist and appends every new segment. */
    private final class Track {
        final String name, playlistUrl;
        final boolean main;
        final Map<String, byte[]> keys = new HashMap<>();
        Hls next;
        volatile double recorded;
        volatile double until = -1;
        volatile boolean closing;
        long last = Long.MIN_VALUE;
        int part = 0;
        long offset;
        String file, ext;
        String mapId = "";
        final byte[] buf = new byte[1 << 16];
        final Pace pace = new Pace();
        Drive out;
        FileOutputStream list;
        int syncs;
        boolean cut;
        double lastLength;
        IOException failure;

        Track(String name, String url, Hls first, boolean main) {
            this.name = name;
            this.playlistUrl = url;
            this.next = first;
            this.main = main;
        }

        boolean done() { return stop || (main ? timeUp() : closing && recorded >= until) || (!main && maxMs > 0 && recorded * 1000 >= maxMs); }

        void run() throws IOException {
            long lastOk = System.currentTimeMillis();
            try {
                boolean header = resume && restore(), check = header, begun = header;
                if (!header) list = new FileOutputStream(new File(dir, name + ".m3u8"));
                closed.add(name);
                if (closed.size() == tracks) clean = true;
                int refused = 0, missing = 0;
                while (!done()) {
                    if (!main && closing && totalMs <= 0 && System.currentTimeMillis() - lastOk > 20000) return;
                    Hls h = next;
                    next = null;
                    try {
                        if (h == null) h = load();
                    } catch (UnsupportedStream e) {
                        throw e;
                    } catch (IOException e) {
                        if (System.currentTimeMillis() - lastOk > (header && totalMs <= 0 ? liveGiveUpMs : giveUpMs) || (recorded == 0 && !resume && e instanceof Http.StatusException)) throw e;
                        pause(retryMs);
                        continue;
                    }
                    if (h.segments.isEmpty() && h.ended) throw new IOException("Le flux ne contient aucune vidéo");
                    if (begun && !h.ended) throw new Changed();
                    if (h.ended && main) {
                        double d = 0;
                        for (Hls.Segment s : h.segments) d += s.duration;
                        totalMs = d * 1000;
                        film();
                    }
                    if (check) {
                        check = false;
                        boolean same = false;
                        for (Hls.Segment s : h.segments) if (s.seq == last) same = Math.abs(s.duration - lastLength) < 0.01;
                        if (!same) throw new Changed();
                    }
                    if (!header) {
                        line("#EXTM3U\n#EXT-X-VERSION:7\n#EXT-X-TARGETDURATION:" + (int) Math.ceil(Math.max(1, longest(h)) + 1)
                                + "\n#EXT-X-MEDIA-SEQUENCE:0\n#EXT-X-PLAYLIST-TYPE:EVENT\n");
                        header = true;
                        // Live: start near the present instead of replaying the whole window.
                        int keep = 3;
                        if (!h.ended && h.segments.size() > keep) last = h.segments.get(h.segments.size() - keep).seq - 1;
                    } else if (!h.segments.isEmpty() && h.segments.get(h.segments.size() - 1).seq < last - 5) {
                        last = h.segments.get(0).seq - 1; // the server restarted its numbering
                        cut = true;
                    }
                    boolean added = false, failed = false;
                    for (Hls.Segment s : h.segments) {
                        if (s.seq <= last) continue;
                        if (done()) break;
                        long before = last;
                        if (last != Long.MIN_VALUE && s.seq > last + 1) cut = true;
                        last = s.seq;
                        if (s.gap) { cut = true; continue; }
                        if (append(s, !h.ended)) {
                            added = true;
                            refused = missing = 0;
                            lastOk = System.currentTimeMillis();
                            continue;
                        }
                        if (stop) break;
                        if (h.ended) {
                            // A film loses nothing to a cut: only a piece that the server itself does not have is skipped.
                            boolean gone = failure instanceof Http.StatusException && (((Http.StatusException) failure).code == 404 || ((Http.StatusException) failure).code == 410);
                            if (!gone || ++refused < 4 || ++missing > 3) { last = before; failed = true; break; }
                            refused = 0;
                        }
                        cut = true;
                    }
                    if (failed) {
                        if (missing > 3 || System.currentTimeMillis() - lastOk > giveUpMs) throw failure;
                        pause(retryMs);
                        continue; // with a fresh playlist: addresses may have expired
                    }
                    if (h.ended) return;
                    if (!added && System.currentTimeMillis() - lastOk > liveGiveUpMs) throw new IOException("Le flux n'envoie plus de vidéo");
                    if (!done()) pause((long) (1000 * Math.max(1, Math.min(10, h.targetDuration) / 2)));
                }
            } finally {
                try { if (out != null) out.close(); } finally { if (list != null) { try { line("#EXT-X-ENDLIST\n"); } finally { list.close(); } } }
            }
        }

        /** Finds where an earlier run stopped. False when nothing of it can be used. */
        boolean restore() throws IOException {
            File index = new File(dir, name + ".m3u8");
            if (!index.exists()) return false;
            byte[] b;
            try (InputStream in = new java.io.FileInputStream(index)) { b = Http.readAll(in, 50_000_000); }
            File lastFile = null;
            File[] l = dir.listFiles();
            if (l != null) for (File f : l) if (f.getName().startsWith(name + "-") && (lastFile == null || f.getName().compareTo(lastFile.getName()) > 0)) lastFile = f;
            if (lastFile == null) return false;
            long seq = Long.MIN_VALUE, size = -1, at = -1, total = 0;
            double length = -1;
            int keep = 0;
            for (int from = 0, i = 0; i < b.length; i++) {
                if (b[i] != '\n') continue;
                String s = new String(b, from, i - from, StandardCharsets.UTF_8);
                from = i + 1;
                try {
                    if (s.startsWith(SEQ)) seq = Long.parseLong(s.substring(SEQ.length()));
                    else if (s.startsWith("#EXTINF:")) length = Double.parseDouble(s.substring(8, s.indexOf(',')));
                    else if (s.startsWith("#EXT-X-BYTERANGE:")) {
                        size = Long.parseLong(s.substring(17, s.indexOf('@')));
                        at = Long.parseLong(s.substring(s.indexOf('@') + 1));
                    } else if (s.startsWith("#EXT-X-ENDLIST")) break;
                    else if (!s.startsWith("#")) {
                        if (seq == Long.MIN_VALUE || length < 0 || size < 0 || !s.startsWith(name + "-") || s.indexOf('/') >= 0) break;
                        File f = new File(dir, s);
                        if (at + size > (clean || closed.contains(name) || !f.equals(lastFile) ? f.length() : f.length() - rollback)) break;
                        if (!s.equals(file)) { total += offset; part++; }
                        file = s;
                        offset = at + size;
                        last = seq;
                        lastLength = length;
                        recorded += length;
                        keep = i + 1;
                        seq = Long.MIN_VALUE;
                        size = -1;
                        length = -1;
                    }
                } catch (RuntimeException e) { break; } // damaged from here on
            }
            if (keep == 0) return false;
            ext = file.substring(file.lastIndexOf('.') + 1);
            out = new Drive(new File(dir, file), offset);
            list = new FileOutputStream(index, true);
            list.getChannel().truncate(keep);
            list.getChannel().position(keep);
            bytes.addAndGet(total + offset);
            if (main) mediaMs = (long) (recorded * 1000);
            return true;
        }

        double longest(Hls h) {
            double d = h.targetDuration;
            for (Hls.Segment s : h.segments) d = Math.max(d, s.duration);
            return d;
        }

        Hls load() throws IOException {
            HttpURLConnection c = connect(playlistUrl, -1, -1);
            try (InputStream in = c.getInputStream()) {
                String s = new String(Http.readAll(in, 20_000_000), StandardCharsets.UTF_8);
                if (!s.contains("#EXTM3U")) throw new IOException("Playlist HLS invalide");
                return Hls.parse(s, c.getURL());
            } finally { close(c); }
        }

        /** Null for a segment that is not encrypted. */
        Cipher cipher(Hls.Segment s) throws IOException {
            if (s.key == null) return null;
            byte[] iv = s.key.iv;
            if (iv == null) {
                iv = new byte[16];
                for (int k = 0; k < 8; k++) iv[15 - k] = (byte) (s.seq >>> (8 * k));
            }
            byte[] key = keys.get(s.key.url);
            if (key == null) {
                Hls.Part p = new Hls.Part();
                p.url = s.key.url;
                key = get(p);
                if (key.length != 16) throw new UnsupportedStream("Contenu protégé : enregistrement impossible.");
                keys.put(s.key.url, key);
            }
            try {
                Cipher c = Cipher.getInstance("AES/CBC/PKCS5Padding");
                c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
                return c;
            } catch (java.security.GeneralSecurityException e) { throw new UnsupportedStream("Déchiffrement impossible."); }
        }

        byte[] get(Hls.Part p) throws IOException {
            HttpURLConnection c = connect(p.url, p.length > 0 ? p.offset : -1, p.length);
            try (InputStream in = c.getInputStream()) {
                byte[] d = Http.readAll(in, 300_000_000);
                if (p.length > 0 && c.getResponseCode() == 200 && d.length > p.length)
                    return java.util.Arrays.copyOfRange(d, (int) p.offset, (int) (p.offset + p.length));
                long l = length(c);
                if (l > 0 && d.length < l) throw new IOException("Segment incomplet");
                return d;
            } finally { close(c); }
        }

        /** False when the segment could not be fetched; the recording goes on with the next one. */
        boolean append(Hls.Segment s, boolean live) throws IOException {
            checkSpace();
            StringBuilder b = new StringBuilder();
            if ((s.discontinuity || cut) && recorded > 0) b.append("#EXT-X-DISCONTINUITY\n");
            if (s.map != null) {
                if (ext == null) ext = "mp4";
                if (out == null || offset > MAX_FILE) open();
                String id = s.map.url + "@" + s.map.offset;
                if (!id.equals(mapId)) {
                    byte[] init = null;
                    for (int i = 0; i < 3 && init == null; i++) {
                        try { init = get(s.map); } catch (IOException e) { if (i == 2) throw e; pause(700); }
                    }
                    b.append("#EXT-X-MAP:URI=\"").append(file).append("\",BYTERANGE=\"").append(init.length).append('@').append(offset).append("\"\n");
                    out.write(init, init.length);
                    offset += init.length;
                    received(init.length);
                    mapId = id;
                }
            }
            long size = -1;
            for (int i = 0; i < 3 && !stop && size < 0; i++) {
                try {
                    size = copySegment(s, live);
                } catch (UnsupportedStream | DiskException e) {
                    throw e;
                } catch (java.security.GeneralSecurityException e) {
                    throw new IOException("Déchiffrement impossible", e);
                } catch (IOException e) {
                    failure = e;
                    pause(700);
                }
            }
            if (size < 0) return false;
            b.append(String.format(Locale.ROOT, SEQ + "%d\n#EXTINF:%.5f,\n#EXT-X-BYTERANGE:%d@%d\n%s\n", s.seq, s.duration, size, offset, file));
            offset += size;
            line(b.toString());
            if (out.syncs != syncs) { syncs = out.syncs; Disk.sync(list); }
            cut = false;
            recorded += s.duration;
            if (main) mediaMs = (long) (recorded * 1000);
            return true;
        }

        void open() throws IOException {
            if (out != null) out.close();
            file = String.format(Locale.ROOT, "%s-%03d.%s", name, ++part, ext);
            out = new Drive(new File(dir, file), 0);
            syncs = 0;
            offset = 0;
            mapId = "";
        }

        /** Straight from the network to the file, without holding the segment in memory. On failure the file is as before. */
        long copySegment(Hls.Segment s, boolean live) throws IOException, java.security.GeneralSecurityException {
            Cipher cipher = cipher(s);
            HttpURLConnection c = connect(s.url, s.length > 0 ? s.offset : -1, s.length);
            long written = 0, read = 0;
            boolean ok = false;
            try (InputStream in = c.getInputStream()) {
                boolean whole = s.length > 0 && c.getResponseCode() == 200; // the server ignored the range
                long skip = whole ? s.offset : 0, left = s.length > 0 ? s.length : Long.MAX_VALUE, announced = length(c);
                int n;
                while (left > 0 && (n = in.read(buf)) > 0) {
                    if (stop) return -1;
                    read += n;
                    pace.add(n, live);
                    int from = (int) Math.min(skip, n);
                    skip -= from;
                    n = (int) Math.min(n - from, left);
                    if (n <= 0) continue;
                    left -= n;
                    byte[] d = buf;
                    if (cipher != null) {
                        d = cipher.update(buf, from, n);
                        if (d == null) continue;
                        n = d.length;
                    } else if (from > 0) System.arraycopy(buf, from, buf, 0, n);
                    written += put(s, d, n, written == 0);
                }
                if (s.length > 0 ? left > 0 : announced > 0 && read < announced) throw new IOException("Segment incomplet");
                if (cipher != null) {
                    byte[] d = cipher.doFinal();
                    if (d != null && d.length > 0) written += put(s, d, d.length, written == 0);
                }
                if (written == 0) throw new IOException("Segment vide");
                ok = true;
                return written;
            } finally {
                close(c);
                if (!ok && written > 0) {
                    out.truncate(offset);
                    bytes.addAndGet(-written);
                }
            }
        }

        int put(Hls.Segment s, byte[] d, int n, boolean first) throws IOException {
            if (first && s.map == null) {
                if (ext == null) ext = kind(s, d);
                if (out == null || offset > MAX_FILE) open();
            }
            out.write(d, n);
            received(n);
            return n;
        }

        String kind(Hls.Segment s, byte[] d) {
            if (s.map != null) return "mp4";
            if (d.length > 0 && d[0] == 0x47) return "ts";
            if (d.length > 2 && (((d[0] & 255) == 0xFF && (d[1] & 0xF6) == 0xF0) || (d[0] == 'I' && d[1] == 'D' && d[2] == '3'))) return "aac";
            return s.url.toLowerCase(Locale.ROOT).contains(".vtt") ? "vtt" : "ts";
        }

        void line(String s) throws DiskException {
            try { list.write(s.getBytes(StandardCharsets.UTF_8)); } catch (IOException e) { throw new DiskException(e); }
        }
    }
}
