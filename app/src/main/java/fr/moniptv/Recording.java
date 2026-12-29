package fr.moniptv;

import android.content.Context;
import android.net.Uri;
import fr.moniptv.core.Disk;
import fr.moniptv.core.Pieces;
import fr.moniptv.core.Unfinished;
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
    /** A film that is not whole yet and can be taken up again: see note(). */
    public static final String PAUSED = "paused";
    /** Waits for its turn to be downloaded, or for the rest of it. */
    public static final String QUEUED = "queued";

    /** Result of a compression that the user has not accepted yet, and one that is being made. */
    static final String SMALL = "compressed.mp4", PART = "compressed.part";

    public File dir;
    /** Size of the compressed version that waits for a decision, or 0. */
    long small;
    /** Already compressed: once more would only damage it. */
    boolean compressed;
    public String title = "", logo = "", state = DONE, error = "";
    public long started, durationMs, bytes;
    /** Kind of the channel it comes from, or -1. */
    public int type = -1;
    /** Which of several versions it is: country or language code, version as Channel.version, and Recorded.source(). Empty when unknown. */
    public String country = "", version = "", source = "";
    /** How much of the film is here, or -1. */
    public int percent = -1;

    synchronized void save() throws IOException {
        Properties p = new Properties();
        p.setProperty("title", title);
        p.setProperty("logo", logo);
        p.setProperty("state", state);
        p.setProperty("error", error);
        p.setProperty("started", String.valueOf(started));
        p.setProperty("durationMs", String.valueOf(durationMs));
        p.setProperty("bytes", String.valueOf(bytes));
        p.setProperty("percent", String.valueOf(percent));
        p.setProperty("type", String.valueOf(type));
        p.setProperty("compressed", String.valueOf(compressed));
        p.setProperty("country", country);
        p.setProperty("version", version);
        p.setProperty("source", source);
        // In one step: someone reading at this moment, or a power cut, must never find half of it.
        File to = new File(dir, "info.properties"), tmp = new File(dir, "info.tmp");
        try (FileOutputStream o = new FileOutputStream(tmp)) {
            p.store(o, null);
            Disk.sync(o);
        }
        if (!tmp.renameTo(to)) {
            tmp.delete();
            throw new IOException("Écriture impossible");
        }
    }

    static Recording read(File dir) {
        Properties p = new Properties();
        try (InputStream in = new FileInputStream(new File(dir, "info.properties"))) { p.load(in); } catch (IOException | IllegalArgumentException e) { return null; }
        Recording r = new Recording();
        r.dir = dir;
        r.title = p.getProperty("title", dir.getName());
        r.logo = p.getProperty("logo", "");
        r.state = p.getProperty("state", RUNNING); // damaged: checked like a recording that was cut
        r.error = p.getProperty("error", "");
        r.started = number(p.getProperty("started"));
        r.durationMs = number(p.getProperty("durationMs"));
        r.bytes = number(p.getProperty("bytes"));
        r.percent = (int) number(p.getProperty("percent", "-1"));
        r.type = (int) number(p.getProperty("type", "-1"));
        r.country = p.getProperty("country", "");
        r.compressed = p.getProperty("compressed", "").equals("true");
        r.small = new File(dir, SMALL).length();
        r.version = p.getProperty("version", "");
        r.source = p.getProperty("source", "");
        return r;
    }

    /** Not whole yet. */
    boolean paused() { return state.equals(PAUSED) || queued(); }
    boolean queued() { return state.equals(QUEUED); }

    private static long number(String s) {
        try { return s == null ? 0 : Long.parseLong(s); } catch (NumberFormatException e) { return 0; }
    }

    /** Folders that can hold recordings and are reachable now. Reads the disk. */
    private static List<File> volumes(Context c) {
        List<File> l = new ArrayList<>();
        for (Places.Place p : Places.all(c)) if (!p.locked) l.addAll(p.folders());
        return l;
    }

    /** The chosen folder, or internal memory when its drive is not there. */
    public static File target(Context c) {
        List<Places.Place> all = Places.all(c);
        // Android may give another folder of the same drive than last time.
        for (Places.Place p : all) if (!p.locked) for (File f : p.folders()) if (f.getPath().equals(wanted())) return p.dir;
        return all.get(0).dir;
    }

    static String wanted() { return App.me.library.prefs().getString("volume", ""); }

    /** The compressed version takes the place of the original, which is deleted. */
    void adopt() throws IOException {
        File from = new File(dir, SMALL), to = new File(dir, "video-000.mp4");
        if (from.length() == 0) throw new IOException("Version compressée introuvable");
        List<File> old = parts("video");
        old.addAll(parts("audio"));
        Uri before = playUri();
        // One step for the file system: a power cut leaves either the original or the new one. The first name is the one that is played.
        if (!from.renameTo(to)) throw new IOException("Écriture impossible");
        for (String n : new String[] {"index.m3u8", "video.m3u8", "audio.m3u8"}) new File(dir, n).delete();
        for (File f : old) if (!f.equals(to)) f.delete();
        bytes = to.length();
        small = 0;
        compressed = true;
        save();
        Uri after = playUri();
        if (before != null && after != null) {
            App.me.library.history.replace(before.toString(), after.toString());
            App.me.library.history.save();
        }
    }

    /** Null when unknown. The name is compared, never used as a path. */
    static Recording byId(Context c, String id) {
        for (File v : volumes(c)) {
            File[] dirs = v.listFiles();
            if (dirs != null) for (File d : dirs) if (d.getName().equals(id) && d.isDirectory()) return read(d);
        }
        return null;
    }

    /** Folder that a move is filling. */
    static volatile File moving;

    /** Copies to another drive, checks the sizes, then deletes the original. */
    void move(File to, Remux.Progress p) throws IOException {
        File target = new File(to, dir.getName());
        Uri before = playUri();
        // Another folder of the same drive: nothing to copy, and no room needed.
        boolean here = false;
        for (Places.Place x : Places.all(App.me)) here |= x.folders().contains(to) && x.folders().contains(dir.getParentFile());
        if (here && !target.exists() && dir.renameTo(target)) { moved(before, target); return; }
        moving = target;
        try { copy(target, to, p); } finally { moving = null; }
        // An original that stays for now is still in the list, to be deleted again.
        delete();
        moved(before, target);
    }

    private void moved(Uri before, File target) {
        dir = target;
        Uri after = playUri();
        if (before != null && after != null) {
            App.me.library.history.replace(before.toString(), after.toString());
            App.me.library.history.save();
        }
        Recorded.refresh();
    }

    private void copy(File target, File to, Remux.Progress p) throws IOException {
        if (!target.mkdirs()) throw new IOException("Écriture impossible sur ce support");
        File[] files = dir.listFiles();
        if (files == null) throw new IOException("Enregistrement introuvable");
        long total = 0, done = 0;
        for (File f : files) total += f.length();
        try {
            if (to.getUsableSpace() < total + 100_000_000) throw new IOException("Pas assez de place sur ce support");
            byte[] b = new byte[1 << 17];
            long limit = Places.limit(to);
            for (File f : files) {
                if (Pieces.isNext(f)) continue; // goes with the first one: cut again, or put together, as the new drive needs
                File copy = new File(target, f.getName());
                long pending = 0;
                try (Pieces.Reader in = new Pieces.Reader(f); Pieces.Writer out = new Pieces.Writer(copy, 0, limit)) {
                    int n;
                    while ((n = in.read(b, 0, b.length)) > 0) {
                        if (p.cancelled()) throw new IOException("Déplacement annulé");
                        out.write(b, 0, n);
                        done += n;
                        if ((pending += n) > 16_000_000) { out.sync(); pending = 0; p.on((int) (done * 100 / Math.max(1, total))); }
                    }
                }
                if (Pieces.length(copy) != Pieces.length(f)) throw new IOException("Copie incomplète");
            }
        } catch (IOException e) {
            File[] l = target.listFiles();
            if (l != null) for (File f : l) f.delete();
            target.delete();
            throw e;
        }
    }

    /** Gives a description back to a folder that lost its own. False when there is nothing to play. */
    static boolean recover(File dir) {
        Recording r = new Recording();
        r.dir = dir;
        r.title = dir.getName();
        r.started = dir.lastModified();
        if (r.playUri() == null) return false;
        r.repair();
        if (r.title.equals(dir.getName())) r.title = "Enregistrement retrouvé du " + new java.text.SimpleDateFormat("d MMMM yyyy à HH:mm", java.util.Locale.FRENCH).format(new java.util.Date(r.started));
        try { r.save(); } catch (IOException e) { return false; }
        return true;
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
                l.add(r.state.equals(RUNNING) ? RecordService.checked(r) : r);
            }
        }
        // What is running, then the queue in its order, then the rest.
        java.util.Map<Recording, Integer> rank = new java.util.IdentityHashMap<>();
        for (Recording r : l) {
            int p = RecordService.isActive(r.dir) ? 0 : RecordService.position(r.dir.getName());
            rank.put(r, p > 0 || RecordService.isActive(r.dir) ? p : r.queued() ? Integer.MAX_VALUE - 1 : Integer.MAX_VALUE);
        }
        Collections.sort(l, (a, b) -> rank.get(a).intValue() != rank.get(b).intValue() ? Integer.compare(rank.get(a), rank.get(b)) : Long.compare(b.started, a.started));
        return l;
    }

    /** The app or the device stopped during the recording: close the index so that it plays. */
    void repair() {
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
        Unfinished u = Unfinished.read(RecordService.note(dir.getName()));
        state = u != null ? PAUSED : bytes > 0 ? DONE : FAILED;
        if (u != null && u.expected > 0) percent = (int) Math.min(100, bytes * 100 / u.expected);
        error = "Interrompu";
        if (u != null && !u.name.isEmpty() && title.equals(dir.getName())) title = u.name; // its description was lost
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

    /** False when the drive refuses: it then stays in the list, since its room is still taken. */
    public boolean delete() {
        File[] fs = dir.listFiles();
        boolean gone = true;
        File info = new File(dir, "info.properties");
        if (fs != null) for (File f : fs) if (!f.equals(info) && !f.delete() && f.exists()) gone = false;
        if (gone) {
            RecordService.forget(dir.getName());
            info.delete();
            dir.delete();
        }
        Recorded.refresh();
        return gone && !dir.exists();
    }
}
