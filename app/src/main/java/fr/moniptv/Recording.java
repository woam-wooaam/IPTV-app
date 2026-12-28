package fr.moniptv;

import android.content.Context;
import android.net.Uri;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Properties;

/** A recording on disk: one folder with the media and an info.properties file. */
public final class Recording {
    public static final String RUNNING = "running", DONE = "done", FAILED = "failed";

    public File dir;
    public String title = "", logo = "", state = DONE, error = "";
    public long started, durationMs, bytes;

    void save() throws IOException {
        Properties p = new Properties();
        p.setProperty("title", title);
        p.setProperty("logo", logo);
        p.setProperty("state", state);
        p.setProperty("error", error);
        p.setProperty("started", String.valueOf(started));
        p.setProperty("durationMs", String.valueOf(durationMs));
        p.setProperty("bytes", String.valueOf(bytes));
        try (OutputStream o = new FileOutputStream(new File(dir, "info.properties"))) { p.store(o, null); }
    }

    static Recording read(File dir) {
        Properties p = new Properties();
        try (InputStream in = new FileInputStream(new File(dir, "info.properties"))) { p.load(in); } catch (IOException | IllegalArgumentException e) { return null; }
        Recording r = new Recording();
        r.dir = dir;
        r.title = p.getProperty("title", dir.getName());
        r.logo = p.getProperty("logo", "");
        r.state = p.getProperty("state", DONE);
        r.error = p.getProperty("error", "");
        r.started = number(p.getProperty("started"));
        r.durationMs = number(p.getProperty("durationMs"));
        r.bytes = number(p.getProperty("bytes"));
        return r;
    }

    private static long number(String s) {
        try { return s == null ? 0 : Long.parseLong(s); } catch (NumberFormatException e) { return 0; }
    }

    /** Folders that can hold recordings and are reachable now. Reads the disk. */
    private static List<File> volumes(Context c) {
        List<File> l = new ArrayList<>();
        for (Places.Place p : Places.all(c)) if (!p.locked) l.add(p.dir);
        return l;
    }

    /** The chosen folder, or internal memory when its drive is not there. */
    public static File target(Context c) {
        List<File> v = volumes(c);
        for (File f : v) if (f.getPath().equals(wanted())) return f;
        return v.get(0);
    }

    static String wanted() { return App.me.library.prefs().getString("volume", ""); }

    /** Null when unknown. The name is compared, never used as a path. */
    static Recording byId(Context c, String id) {
        for (File v : volumes(c)) {
            File[] dirs = v.listFiles();
            if (dirs != null) for (File d : dirs) if (d.getName().equals(id) && d.isDirectory()) return read(d);
        }
        return null;
    }

    /** Copies to another drive, checks the sizes, then deletes the original. */
    void move(File to, Remux.Progress p) throws IOException {
        File target = new File(to, dir.getName());
        if (!target.mkdirs()) throw new IOException("Écriture impossible sur ce support");
        File[] files = dir.listFiles();
        if (files == null) throw new IOException("Enregistrement introuvable");
        long total = 0, done = 0;
        for (File f : files) total += f.length();
        Uri before = playUri();
        try {
            if (to.getUsableSpace() < total + 100_000_000) throw new IOException("Pas assez de place sur ce support");
            byte[] b = new byte[1 << 17];
            for (File f : files) {
                long pending = 0;
                try (InputStream in = new FileInputStream(f); FileOutputStream out = new FileOutputStream(new File(target, f.getName()))) {
                    int n;
                    while ((n = in.read(b)) > 0) {
                        if (p.cancelled()) throw new IOException("Déplacement annulé");
                        out.write(b, 0, n);
                        done += n;
                        if ((pending += n) > 16_000_000) { out.getFD().sync(); pending = 0; p.on((int) (done * 100 / Math.max(1, total))); }
                    }
                    out.getFD().sync();
                }
                if (new File(target, f.getName()).length() != f.length()) throw new IOException("Copie incomplète");
            }
        } catch (IOException e) {
            File[] l = target.listFiles();
            if (l != null) for (File f : l) f.delete();
            target.delete();
            throw e.getMessage() != null && e.getMessage().contains("EFBIG") ? new IOException("Fichier trop gros pour ce support : formate-le en exFAT (FAT32 s'arrête à 4 Go)") : e;
        }
        delete();
        dir = target;
        Uri after = playUri();
        if (before != null && after != null) {
            App.me.library.history.replace(before.toString(), after.toString());
            App.me.library.history.save();
        }
    }

    /** Newest first. Reads the disk: call it off the main thread. */
    public static List<Recording> all(Context c) {
        List<Recording> l = new ArrayList<>();
        for (File v : volumes(c)) {
            File[] dirs = v.listFiles();
            if (dirs == null) continue;
            for (File d : dirs) {
                Recording r = d.isDirectory() ? read(d) : null;
                if (r == null) continue;
                if (r.state.equals(RUNNING) && !RecordService.isActive(d)) r.repair();
                l.add(r);
            }
        }
        Collections.sort(l, (a, b) -> Long.compare(b.started, a.started));
        return l;
    }

    /** The app or the device stopped during the recording: close the index so that it plays. */
    private void repair() {
        for (String n : new String[] {"video.m3u8", "audio.m3u8"}) {
            File f = new File(dir, n);
            if (!f.exists()) continue;
            try (RandomAccessFile a = new RandomAccessFile(f, "rw")) {
                byte[] end = "#EXT-X-ENDLIST\n".getBytes(StandardCharsets.UTF_8), tail = new byte[end.length];
                if (a.length() >= end.length) {
                    a.seek(a.length() - end.length);
                    a.readFully(tail);
                }
                if (!Arrays.equals(end, tail)) {
                    a.seek(a.length());
                    a.write(end);
                }
            } catch (IOException ignored) { }
        }
        bytes = 0;
        for (File f : parts("video")) bytes += f.length();
        for (File f : parts("audio")) bytes += f.length();
        state = bytes > 0 ? DONE : FAILED;
        error = "Interrompu";
        try { save(); } catch (IOException ignored) { }
    }

    public List<File> parts(String kind) {
        List<File> l = new ArrayList<>();
        File[] fs = dir.listFiles();
        if (fs != null) for (File f : fs) if (f.getName().startsWith(kind + "-")) l.add(f);
        Collections.sort(l);
        return l;
    }

    /** Null when nothing was saved. */
    public Uri playUri() {
        List<File> v = parts("video");
        if (v.isEmpty() || v.get(0).length() == 0) return null;
        File index = new File(dir, "index.m3u8");
        return Uri.fromFile(index.exists() ? index : v.get(0));
    }

    public void delete() {
        File[] fs = dir.listFiles();
        if (fs != null) for (File f : fs) f.delete();
        dir.delete();
    }
}
