package fr.moniptv.core;

import java.io.Closeable;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * One large file kept in several, for FAT32 drives, which refuse 4 GB and more: video-001.mkv, video-001.mkv.002, video-001.mkv.003...
 * The bytes are only cut: put end to end they are the original file.
 */
public final class Pieces {
    /** Size of the pieces where the drive needs them. */
    public static final long SAFE = 3_900_000_000L;
    /** Largest file on FAT32. Not final: the tests lower it. */
    static long fat = 4_294_967_295L;

    private Pieces() {}

    private static File piece(File first, int number) { return number == 1 ? first : new File(first.getPath() + String.format(java.util.Locale.ROOT, ".%03d", number)); }

    /** True for the second piece and the following ones. */
    public static boolean isNext(File f) { return f.getName().matches(".+\\.[a-z0-9]+\\.\\d{3}"); }

    /** The file and those that continue it. */
    public static List<File> of(File first) {
        List<File> l = new ArrayList<>();
        l.add(first);
        for (int i = 2; ; i++) {
            File f = piece(first, i);
            if (!f.exists()) return l;
            l.add(f);
        }
    }

    public static long length(File first) {
        long n = 0;
        for (File f : of(first)) n += f.length();
        return n;
    }

    public static void delete(File first) { for (File f : of(first)) f.delete(); }

    /**
     * Largest piece for a removable drive, or 0 when large files are fine. id: its name under /storage, mounts: lines of /proc/self/mounts.
     * When the kind of drive is unknown, pieces are the safe choice.
     */
    public static long limit(String id, List<String> mounts) {
        if (id.matches("[0-9A-Fa-f]{16}")) return 0; // an NTFS number
        for (String l : mounts) {
            String[] p = l.split(" ");
            if (p.length < 3 || !p[1].endsWith("/" + id)) continue;
            if (p[2].matches("exfat|texfat|ntfs|ntfs3|tntfs|ufsd|fuseblk|ext[234]|f2fs|hfsplus|btrfs")) return 0;
        }
        return SAFE;
    }

    /** Reads the pieces as one file. */
    public static final class Reader implements Closeable {
        private final List<File> files;
        private final long[] start;
        private RandomAccessFile open;
        private int at = -1;
        private long position;

        public Reader(File first) {
            files = of(first);
            start = new long[files.size() + 1];
            for (int i = 0; i < files.size(); i++) start[i + 1] = start[i] + files.get(i).length();
        }

        public long length() { return start[start.length - 1]; }
        public void seek(long to) { position = to; }

        /** -1 at the end. */
        public int read(byte[] b, int offset, int n) throws IOException {
            if (n == 0) return 0;
            if (position >= length()) return -1;
            int i = 0;
            while (position >= start[i + 1]) i++;
            if (i != at) {
                close();
                open = new RandomAccessFile(files.get(i), "r");
                at = i;
            }
            open.seek(position - start[i]);
            int k = open.read(b, offset, (int) Math.min(n, start[i + 1] - position));
            if (k > 0) position += k;
            return k;
        }

        public void readFully(byte[] b) throws IOException {
            for (int got = 0; got < b.length;) {
                int k = read(b, got, b.length - got);
                if (k <= 0) throw new java.io.EOFException();
                got += k;
            }
        }

        @Override public void close() throws IOException {
            if (open != null) open.close();
            open = null;
            at = -1;
        }
    }

    /** Writes one file, in pieces where the drive needs them. */
    public static final class Writer implements Closeable {
        private final File first;
        private long limit;
        private FileOutputStream out;
        private int number = 1;
        private long size;

        /** Keeps the first bytes of what exists. limit: from limit(); 0: a single file, cut only if the drive refuses it; negative: never cut. */
        public Writer(File first, long keep, long limit) throws IOException {
            this.first = first;
            this.limit = limit;
            List<File> l = keep > 0 ? of(first) : Collections.<File>emptyList();
            long left = keep;
            for (int i = 0; i < l.size() - 1 && left > l.get(i).length(); i++) {
                left -= l.get(i).length();
                number++;
            }
            for (int i = of(first).size(); i > number; i--) piece(first, i).delete();
            out = new FileOutputStream(piece(first, number), keep > 0);
            if (keep > 0) truncate(left);
        }

        /** Size of the last piece. */
        public void truncate(long to) throws IOException {
            out.getChannel().truncate(to);
            out.getChannel().position(to);
            size = to;
        }

        public void write(byte[] b, int offset, int n) throws IOException {
            if (limit > 0 && size > 0 && size + n > limit) next();
            try {
                out.write(b, offset, n);
            } catch (IOException e) {
                if (limit != 0 || size + n <= fat) throw e;
                // Too large for this drive after all.
                limit = Math.min(SAFE, fat);
                truncate(size);
                next();
                out.write(b, offset, n);
            }
            size += n;
        }

        private void next() throws IOException {
            close();
            out = new FileOutputStream(piece(first, ++number));
            size = 0;
        }

        public void sync() { Disk.sync(out); }

        @Override public void close() throws IOException {
            Disk.sync(out);
            out.close();
            if (piece(first, number).length() != size) throw new IOException("fichier incomplet sur ce stockage");
        }
    }
}
