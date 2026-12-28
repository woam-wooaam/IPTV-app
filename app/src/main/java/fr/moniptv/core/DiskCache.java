package fr.moniptv.core;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Keeps the total size of some folders under a limit by deleting the files used longest ago. */
public final class DiskCache {
    private static final long DAY = 24L * 3600 * 1000;

    private final File[] dirs;
    private long limit, used = -1;

    public DiskCache(long limit, File... dirs) {
        this.limit = limit;
        this.dirs = dirs;
    }

    /** Reads the disk the first time. */
    public synchronized long used() {
        if (used < 0) {
            used = 0;
            for (File f : files()) used += f.length();
        }
        return used;
    }

    public synchronized void setLimit(long bytes) {
        limit = bytes;
        trim();
    }

    /** Call after writing a file. */
    public synchronized void added(File f) {
        if (used < 0) used(); else used += f.length();
        trim();
    }

    /** Call when a file is read; the date is written at most once a day to spare the storage. */
    public static void touch(File f) {
        long now = System.currentTimeMillis();
        if (now - f.lastModified() > DAY) f.setLastModified(now);
    }

    public synchronized void clear() {
        for (File f : files()) f.delete();
        used = -1;
    }

    /** Goes down to 80 % so that the next picture does not start another clean-up. */
    private void trim() {
        if (used() <= limit) return;
        List<File> l = files();
        // Dates are read once: another thread may change them while the list is being sorted.
        Map<File, Long> date = new HashMap<>();
        used = 0;
        for (File f : l) {
            date.put(f, f.lastModified());
            used += f.length();
        }
        Collections.sort(l, (a, b) -> Long.compare(date.get(a), date.get(b)));
        for (File f : l) {
            if (used <= limit * 8 / 10) return;
            long n = f.length();
            if (f.delete()) used -= n;
        }
    }

    private List<File> files() {
        List<File> l = new ArrayList<>();
        for (File d : dirs) {
            File[] a = d.listFiles();
            if (a != null) for (File f : a) if (f.isFile()) l.add(f);
        }
        return l;
    }
}
