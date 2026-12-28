package fr.moniptv.core;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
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
 */
public final class StreamRecorder implements Runnable {
    public static final class UnsupportedStream extends IOException {
        UnsupportedStream(String m) { super(m); }
    }

    /** FAT32 drives refuse files of 4 GB and more. */
    private static final long MAX_FILE = 3_900_000_000L;
    private static final long MIN_FREE = 200_000_000L;
    private static final long GIVE_UP_MS = 120_000;

    private final String url;
    private final Http http;
    private final File dir;
    private final long maxMs;
    private final AtomicLong bytes = new AtomicLong();
    private volatile boolean stop;
    private volatile long mediaMs;
    private volatile long expected = -1;
    private volatile IOException sideError;
    private volatile String error;
    private volatile boolean finished;
    private final long startedAt = System.currentTimeMillis();
    private volatile HttpURLConnection current;

    /** maxMs &lt;= 0: until stop() is called or the content ends. */
    public StreamRecorder(String url, String userAgent, String referrer, Auth auth, File dir, long maxMs) {
        this.url = url;
        this.http = new Http(userAgent, referrer, auth);
        this.dir = dir;
        this.maxMs = maxMs;
    }

    public void stop() {
        stop = true;
        HttpURLConnection c = current;
        // A plain TS connection may block in read(); closing it from another thread frees it.
        if (c != null) new Thread(c::disconnect).start();
    }

    public long bytes() { return bytes.get(); }
    public long elapsedMs() { return mediaMs > 0 ? mediaMs : System.currentTimeMillis() - startedAt; }
    /** 0..100, or -1 when the length is unknown (live). */
    public int percent() { return expected > 0 ? (int) Math.min(100, bytes.get() * 100 / expected) : -1; }
    public boolean isFinished() { return finished; }
    /** Null when the recording ended normally. What was saved before an error stays usable. */
    public String error() { return error; }

    @Override public void run() {
        try {
            if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Impossible de créer le dossier d'enregistrement");
            record();
        } catch (UnsupportedStream e) {
            error = e.getMessage();
        } catch (IOException | RuntimeException e) {
            if (!stop) error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        } finally {
            finished = true;
        }
    }

    private boolean timeUp() { return maxMs > 0 && elapsedMs() >= maxMs; }

    private void checkSpace() throws IOException {
        long free = dir.getUsableSpace();
        if (free > 0 && free < MIN_FREE) throw new IOException("Espace de stockage presque plein : enregistrement arrêté.");
    }

    private void pause(long ms) {
        long end = System.currentTimeMillis() + ms;
        while (!stop && System.currentTimeMillis() < end) {
            try { Thread.sleep(Math.min(200, Math.max(1, end - System.currentTimeMillis()))); } catch (InterruptedException e) { stop = true; }
        }
    }

    private void record() throws IOException {
        checkSpace();
        HttpURLConnection c = http.open(url, -1, -1);
        current = c;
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
            c.disconnect();
            current = null;
            hls(Hls.parse(body, base), base.toString());
        } else if (text.contains("<MPD")) {
            c.disconnect();
            throw new UnsupportedStream("Les flux DASH (.mpd) ne peuvent pas être enregistrés.");
        } else if (start.startsWith("<")) {
            c.disconnect();
            throw new UnsupportedStream("Ce lien ouvre une page web, pas une vidéo.");
        } else {
            copy(c, in, extension(head, n));
        }
    }

    // ---- Direct streams and files ----

    private static String extension(byte[] b, int n) {
        if (n > 188 && b[0] == 0x47 && b[188] == 0x47) return "ts";
        if (n > 8 && b[4] == 'f' && b[5] == 't' && b[6] == 'y' && b[7] == 'p') return "mp4";
        if (n > 4 && (b[0] & 255) == 0x1A && (b[1] & 255) == 0x45) return "mkv";
        if (n > 12 && b[0] == 'R' && b[8] == 'A' && b[9] == 'V' && b[10] == 'I') return "avi";
        return n > 0 && b[0] == 0x47 ? "ts" : "mp4";
    }

    private void copy(HttpURLConnection c, InputStream in, String ext) throws IOException {
        long total = length(c);
        expected = total;
        long lastOk = System.currentTimeMillis(), lastCheck = 0;
        byte[] buf = new byte[1 << 16];
        try (OutputStream out = new FileOutputStream(new File(dir, "video-001." + ext))) {
            while (true) {
                try {
                    int n;
                    while (!stop && !(total < 0 && timeUp()) && (n = in.read(buf)) > 0) {
                        try { out.write(buf, 0, n); } catch (IOException e) { throw new DiskException(e); }
                        bytes.addAndGet(n);
                        lastOk = System.currentTimeMillis();
                        if (lastOk - lastCheck > 5000) { checkSpaceDisk(); lastCheck = lastOk; }
                    }
                } catch (DiskException e) {
                    throw e;
                } catch (IOException e) {
                    if (stop) return;
                }
                c.disconnect();
                if (stop || (total < 0 && timeUp()) || (total > 0 && bytes.get() >= total)) return;
                // The connection dropped: carry on where it stopped (file) or reconnect (live).
                while (true) {
                    if (System.currentTimeMillis() - lastOk > GIVE_UP_MS) throw new IOException("Connexion au flux perdue");
                    pause(2000);
                    if (stop) return;
                    try {
                        c = total > 0 ? http.open(url, bytes.get(), -1) : http.open(url, -1, -1);
                        if (total > 0 && c.getResponseCode() != 206) throw new UnsupportedStream("Connexion coupée ; le serveur ne permet pas de reprendre le téléchargement.");
                        current = c;
                        in = c.getInputStream();
                        break;
                    } catch (UnsupportedStream e) {
                        throw e;
                    } catch (IOException e) {
                        // try again until the delay above runs out
                    }
                }
            }
        }
    }

    private static final class DiskException extends IOException {
        DiskException(IOException e) { super("Écriture impossible : " + e.getMessage(), e); }
    }

    private void checkSpaceDisk() throws DiskException {
        try { checkSpace(); } catch (IOException e) { throw new DiskException(e); }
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
        Hls.Variant v = first.best();
        if (v != null) { media = v.url; audio = v.audioUrl; first = null; }
        if (audio != null && audio.equals(media)) audio = null;
        StringBuilder m = new StringBuilder("#EXTM3U\n#EXT-X-VERSION:7\n");
        if (audio != null) m.append("#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a\",NAME=\"Audio\",DEFAULT=YES,AUTOSELECT=YES,URI=\"audio.m3u8\"\n");
        m.append("#EXT-X-STREAM-INF:BANDWIDTH=").append(v != null && v.bandwidth > 0 ? v.bandwidth : 3000000);
        if (audio != null) m.append(",AUDIO=\"a\"");
        m.append("\nvideo.m3u8\n");
        try (OutputStream o = new FileOutputStream(new File(dir, "index.m3u8"))) { o.write(m.toString().getBytes(StandardCharsets.UTF_8)); }

        Track video = new Track("video", media, first, true);
        if (audio == null) { video.run(); return; }
        Track sound = new Track("audio", audio, null, false);
        Thread t = new Thread(() -> {
            try { sound.run(); } catch (IOException | RuntimeException e) {
                sideError = e instanceof IOException ? (IOException) e : new IOException(e);
            }
        }, "rec-audio");
        t.start();
        try {
            video.run();
        } finally {
            sound.until = video.recorded;
            sound.closing = true;
            try { t.join(30000); } catch (InterruptedException ignored) { }
            if (t.isAlive()) { stop = true; }
        }
        if (sideError != null && !stop) throw new IOException("Son interrompu : " + sideError.getMessage());
    }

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
        OutputStream out, list;
        boolean cut;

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
                list = new FileOutputStream(new File(dir, name + ".m3u8"));
                boolean header = false;
                while (!done()) {
                    if (!main && closing && System.currentTimeMillis() - lastOk > 20000) return;
                    Hls h = next;
                    next = null;
                    try {
                        if (h == null) h = load();
                    } catch (UnsupportedStream e) {
                        throw e;
                    } catch (IOException e) {
                        if (System.currentTimeMillis() - lastOk > GIVE_UP_MS || (recorded == 0 && e instanceof Http.StatusException)) throw e;
                        pause(2000);
                        continue;
                    }
                    if (h.segments.isEmpty() && h.ended) throw new IOException("Le flux ne contient aucune vidéo");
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
                    boolean added = false;
                    for (Hls.Segment s : h.segments) {
                        if (s.seq <= last) continue;
                        if (done()) break;
                        if (last != Long.MIN_VALUE && s.seq > last + 1) cut = true;
                        last = s.seq;
                        if (s.gap) { cut = true; continue; }
                        byte[] data = fetch(s);
                        if (stop && data == null) break;
                        if (data == null) { cut = true; continue; }
                        append(s, data);
                        added = true;
                        lastOk = System.currentTimeMillis();
                    }
                    if (h.ended) return;
                    if (!added && System.currentTimeMillis() - lastOk > GIVE_UP_MS) throw new IOException("Le flux n'envoie plus de vidéo");
                    if (!done()) pause((long) (1000 * Math.max(1, Math.min(10, h.targetDuration) / 2)));
                }
            } finally {
                try { if (list != null) { line("#EXT-X-ENDLIST\n"); list.close(); } } finally { if (out != null) out.close(); }
            }
        }

        double longest(Hls h) {
            double d = h.targetDuration;
            for (Hls.Segment s : h.segments) d = Math.max(d, s.duration);
            return d;
        }

        Hls load() throws IOException {
            HttpURLConnection c = http.open(playlistUrl, -1, -1);
            try (InputStream in = c.getInputStream()) {
                String s = new String(Http.readAll(in, 20_000_000), StandardCharsets.UTF_8);
                if (!s.contains("#EXTM3U")) throw new IOException("Playlist HLS invalide");
                return Hls.parse(s, c.getURL());
            } finally { c.disconnect(); }
        }

        /** Null when the segment could not be fetched; the recording goes on with the next one. */
        byte[] fetch(Hls.Segment s) throws IOException {
            for (int i = 0; i < 3 && !stop; i++) {
                try {
                    byte[] d = get(s);
                    if (s.key == null) return d;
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
                    Cipher c = Cipher.getInstance("AES/CBC/PKCS5Padding");
                    c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
                    return c.doFinal(d);
                } catch (UnsupportedStream e) {
                    throw e;
                } catch (java.security.GeneralSecurityException e) {
                    throw new IOException("Déchiffrement impossible", e);
                } catch (IOException e) {
                    pause(700);
                }
            }
            return null;
        }

        byte[] get(Hls.Part p) throws IOException {
            HttpURLConnection c = http.open(p.url, p.length > 0 ? p.offset : -1, p.length);
            try (InputStream in = c.getInputStream()) {
                byte[] d = Http.readAll(in, 300_000_000);
                if (p.length > 0 && c.getResponseCode() == 200 && d.length > p.length)
                    return java.util.Arrays.copyOfRange(d, (int) p.offset, (int) (p.offset + p.length));
                long l = length(c);
                if (l > 0 && d.length < l) throw new IOException("Segment incomplet");
                return d;
            } finally { c.disconnect(); }
        }

        void append(Hls.Segment s, byte[] d) throws IOException {
            checkSpace();
            StringBuilder b = new StringBuilder();
            boolean discontinuity = (s.discontinuity || cut) && recorded > 0;
            if (ext == null) ext = kind(s, d);
            if (out == null || offset + d.length > MAX_FILE) {
                if (out != null) out.close();
                file = String.format(Locale.ROOT, "%s-%03d.%s", name, ++part, ext);
                out = new FileOutputStream(new File(dir, file));
                offset = 0;
                mapId = "";
            }
            if (discontinuity) b.append("#EXT-X-DISCONTINUITY\n");
            if (s.map != null) {
                String id = s.map.url + "@" + s.map.offset;
                if (!id.equals(mapId)) {
                    byte[] init = null;
                    for (int i = 0; i < 3 && init == null; i++) {
                        try { init = get(s.map); } catch (IOException e) { if (i == 2) throw e; pause(700); }
                    }
                    b.append("#EXT-X-MAP:URI=\"").append(file).append("\",BYTERANGE=\"").append(init.length).append('@').append(offset).append("\"\n");
                    write(init);
                    mapId = id;
                }
            }
            b.append(String.format(Locale.ROOT, "#EXTINF:%.5f,\n#EXT-X-BYTERANGE:%d@%d\n%s\n", s.duration, d.length, offset, file));
            write(d);
            line(b.toString());
            cut = false;
            recorded += s.duration;
            if (main) mediaMs = (long) (recorded * 1000);
        }

        String kind(Hls.Segment s, byte[] d) {
            if (s.map != null) return "mp4";
            if (d.length > 0 && d[0] == 0x47) return "ts";
            if (d.length > 2 && (((d[0] & 255) == 0xFF && (d[1] & 0xF6) == 0xF0) || (d[0] == 'I' && d[1] == 'D' && d[2] == '3'))) return "aac";
            return s.url.toLowerCase(Locale.ROOT).contains(".vtt") ? "vtt" : "ts";
        }

        void write(byte[] d) throws IOException {
            out.write(d);
            offset += d.length;
            bytes.addAndGet(d.length);
        }

        void line(String s) throws IOException { list.write(s.getBytes(StandardCharsets.UTF_8)); }
    }
}
