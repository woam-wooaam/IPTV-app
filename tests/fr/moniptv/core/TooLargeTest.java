package fr.moniptv.core;

import java.io.File;
import java.util.Arrays;
import java.util.Random;

/** To run with "ulimit -f 1000": the system then really refuses to go beyond 1 MB in a file, as FAT32 does at 4 GB. */
public class TooLargeTest {
    public static void main(String[] a) throws Exception {
        byte[] b = new byte[3_500_000];
        new Random(1).nextBytes(b);
        File f = new File(a[0], "video-001.mkv");
        String refused = "";
        try (Pieces.Writer w = new Pieces.Writer(f, 0, -1)) { for (int i = 0; i < b.length; i += 65_536) w.write(b, i, Math.min(65_536, b.length - i)); } catch (java.io.IOException e) { refused = String.valueOf(e.getMessage()); }
        Pieces.delete(f);
        Pieces.fat = 1_000_000;
        try (Pieces.Writer w = new Pieces.Writer(f, 0, 0)) { for (int i = 0; i < b.length; i += 65_536) w.write(b, i, Math.min(65_536, b.length - i)); }
        byte[] c = new byte[b.length];
        try (Pieces.Reader r = new Pieces.Reader(f)) { r.readFully(c); }
        boolean ok = refused.contains("too large") && Pieces.of(f).size() == 4 && Arrays.equals(b, c);
        System.out.println((ok ? "fichier trop gros : tests OK (" : "ECHEC (") + refused + ", " + Pieces.of(f).size() + " morceaux)");
    }
}
