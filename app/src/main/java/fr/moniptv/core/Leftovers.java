package fr.moniptv.core;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Finds what takes room on a drive: recordings, what interrupted work left behind, and the rest. Only reads, except delete(). */
public final class Leftovers {
    /** The names that this app gives to the folder of a recording. */
    public static final java.util.regex.Pattern NAME = java.util.regex.Pattern.compile("\\d{8}-\\d{6}(-\\d{3})?");
    public static final int LOST = 0, RECEIVED = 1, TEMPORARY = 2, FRAGMENTS = 3;
    /** Work that is going on writes all the time. */
    static final long RECENT = 10 * 60_000L;
    private static final int MOST = 300_000;

    public static final class Item {
        public File file;
        public long bytes, last;
        /** LOST: a recording without its description, that can be shown again. RECEIVED: sent by a phone, not whole. TEMPORARY: unfinished conversion or compression.
         *  FRAGMENTS: made by the system from a damaged drive; may hold files of anything. */
        public int kind;
    }

    /** Files and bytes found; hidden: some folders could not be opened. */
    public static final class Size {
        public long bytes, last;
        public int files;
        public boolean hidden;
    }

    private Leftovers() {}

    public static Size size(File f) {
        Size s = new Size();
        add(f, s, 0);
        return s;
    }

    private static void add(File f, Size s, int depth) {
        s.last = Math.max(s.last, f.lastModified());
        if (!f.isDirectory()) { s.bytes += f.length(); s.files++; return; }
        File[] l = depth > 40 || s.files > MOST || link(f) ? null : f.listFiles();
        if (l == null) { s.hidden = true; return; }
        for (File x : l) add(x, s, depth + 1);
    }

    /** What nothing shows in one folder of recordings. busy: folders being written to. */
    public static List<Item> in(File recordings, Set<String> busy, long now) {
        List<Item> out = new ArrayList<>();
        File[] l = recordings.listFiles();
        if (l == null) return out;
        for (File f : l) {
            if (busy.contains(f.getPath())) continue;
            if (f.getName().equals(".reception")) {
                File[] r = f.listFiles();
                if (r != null) for (File x : r) add(out, x, RECEIVED, now);
            } else if (!f.isDirectory()) {
                if (f.getName().matches("essai-?\\d+\\.tmp")) add(out, f, TEMPORARY, now);
            } else if (new File(f, "info.properties").exists()) {
                for (String n : new String[] {"conversion.tmp", "compressed.part", "info.tmp"}) if (new File(f, n).exists()) add(out, new File(f, n), TEMPORARY, now);
            } else if (NAME.matcher(f.getName()).matches() && ours(f)) add(out, f, LOST, now);
        }
        Collections.sort(out, (a, b) -> Long.compare(b.bytes, a.bytes));
        return out;
    }

    /** The person may have chosen a folder with other things in it: a folder with anything that this app does not write is left alone. */
    private static boolean ours(File dir) {
        File[] l = dir.listFiles();
        if (l == null) return false;
        for (File f : l) if (f.isDirectory() || !f.getName().matches("(video|audio|index|info|compressed|conversion|thumb)[-.].*")) return false;
        return true;
    }

    /** Bytes of the recordings and leftovers of one folder, without what else it holds. */
    public static long bytes(File recordings) {
        long n = 0;
        File[] l = recordings.listFiles();
        if (l != null) for (File f : l) {
            String s = f.getName();
            if (s.equals(".reception") || s.matches("essai-?\\d+\\.tmp") || NAME.matcher(s).matches() && (new File(f, "info.properties").exists() || ours(f))) n += size(f).bytes;
        }
        return n;
    }

    private static void add(List<Item> out, File f, int kind, long now) {
        Size s = size(f);
        if (kind != FRAGMENTS && Math.abs(now - s.last) < RECENT) return;
        Item i = new Item();
        i.file = f;
        i.bytes = s.bytes;
        i.last = s.last;
        i.kind = kind;
        out.add(i);
    }

    /** Pieces of files that Android (LOST.DIR) or Windows (FOUND.000) gathers after a drive was pulled out while writing. */
    public static List<Item> fragments(File root) {
        List<Item> out = new ArrayList<>();
        File[] l = root.listFiles();
        if (l != null) for (File f : l) if (f.isDirectory() && f.getName().toUpperCase(java.util.Locale.ROOT).matches("LOST\\.DIR|FOUND\\.\\d{3}")) add(out, f, FRAGMENTS, 0);
        for (int i = out.size() - 1; i >= 0; i--) if (out.get(i).bytes == 0) out.remove(i);
        return out;
    }

    /** True when nothing is left. root: the folder it must be in; anything else is refused. */
    public static boolean delete(File f, File root) {
        if (!f.getPath().startsWith(root.getPath() + "/") || f.getPath().contains("/../")) return false;
        File[] l = f.isDirectory() && !link(f) ? f.listFiles() : null;
        if (l != null) for (File x : l) delete(x, root);
        return f.delete() || !f.exists();
    }

    private static boolean link(File f) {
        try {
            File at = f.getParentFile() == null ? f : new File(f.getParentFile().getCanonicalFile(), f.getName());
            return !at.getCanonicalFile().equals(at.getAbsoluteFile());
        } catch (java.io.IOException e) { return true; }
    }

    public static long total(List<Item> l) {
        long n = 0;
        for (Item i : l) n += i.bytes;
        return n;
    }

    /** Paths of these files. */
    public static Set<String> paths(List<File> l) {
        Set<String> s = new HashSet<>();
        for (File f : l) s.add(f.getPath());
        return s;
    }
}
