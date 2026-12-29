package fr.moniptv.core;

import java.io.*;
import java.nio.file.*;
import java.util.*;

/** What interrupted work leaves on a drive is found, and nothing else is touched. */
public class LeftoversTest {
    static int bad;
    static void check(String what, boolean ok) { if (!ok) { bad++; System.out.println("ECHEC " + what); } }
    static File put(File f, int size, long age) throws IOException {
        f.getParentFile().mkdirs();
        try (FileOutputStream o = new FileOutputStream(f)) { o.write(new byte[size]); }
        f.setLastModified(System.currentTimeMillis() - age);
        f.getParentFile().setLastModified(System.currentTimeMillis() - age);
        return f;
    }

    public static void main(String[] a) throws Exception {
        long day = 24 * 3600_000L, now = System.currentTimeMillis();
        File root = new File(a[0], "cle"), rec = new File(root, "Mon IPTV/Enregistrements");
        put(new File(rec, "20261201-101010-001/video-000.mp4"), 5000, day);
        put(new File(rec, "20261201-101010-001/info.properties"), 10, day);
        put(new File(rec, "20261202-101010-002/video-001.mkv"), 7000, day);
        put(new File(rec, "20261202-101010-002/video-001.mkv.002"), 3000, day);
        put(new File(rec, "20261203-101010-003/video-000.ts"), 6000, day);
        put(new File(rec, "20261203-101010-003/conversion.tmp"), 4000, day);
        put(new File(rec, "20261203-101010-003/info.properties"), 10, day);
        put(new File(rec, ".reception/abc/video-000.mp4"), 2000, day);
        put(new File(rec, "20261204-101010-004/video-001.mkv"), 900, 1000);
        put(new File(rec, "20261205-101010-005/video-001.mkv"), 800, day);
        put(new File(rec, "Vacances/photo.jpg"), 1234, day);
        put(new File(rec, "essai123.tmp"), 0, day);
        // A folder of the person's own may be chosen.
        put(new File(rec, "travail.tmp"), 0, day);
        put(new File(rec, "20250704-153000/IMG_1.jpg"), 0, day);
        put(new File(rec, "20250705-153000/video-1/x.mp4"), 0, day);
        put(new File(root, "LOST.DIR/1234"), 9000, day);
        put(new File(root, "Photos/x.jpg"), 100, day);
        List<Leftovers.Item> l = Leftovers.in(rec, Collections.singleton(new File(rec, "20261205-101010-005").getPath()), now);
        StringBuilder b = new StringBuilder();
        for (Leftovers.Item i : l) b.append(i.kind).append(':').append(i.file.getName()).append(':').append(i.bytes).append(' ');
        check("restes : " + b, b.toString().equals("0:20261202-101010-002:10000 2:conversion.tmp:4000 1:abc:2000 2:essai123.tmp:0 "));
        check("total", Leftovers.total(l) == 16000);
        List<Leftovers.Item> f = Leftovers.fragments(root);
        check("place de Mon IPTV seulement : " + Leftovers.bytes(rec), Leftovers.bytes(rec) == 5010 + 10000 + 10010 + 2000 + 900 + 800);
        check("fragments", f.size() == 1 && f.get(0).bytes == 9000);
        check("taille de la clé", Leftovers.size(root).bytes == 5010 + 10000 + 10010 + 2000 + 900 + 800 + 1234 + 9000 + 100);
        check("hors du dossier : refusé", !Leftovers.delete(new File(root, "Photos"), rec) && !Leftovers.delete(rec, rec) && !Leftovers.delete(new File(rec, "../../Photos"), rec) && new File(root, "Photos/x.jpg").exists());
        // A link must not lead the deletion elsewhere.
        Files.createSymbolicLink(new File(rec, "20261202-101010-002/lien").toPath(), new File(root, "Photos").toPath());
        for (Leftovers.Item i : l) check("supprimé " + i.file.getName(), Leftovers.delete(i.file, rec) && !i.file.exists());
        check("le reste est intact", new File(root, "Photos/x.jpg").exists() && new File(rec, "Vacances/photo.jpg").exists() && new File(rec, "travail.tmp").exists() && new File(rec, "20250704-153000/IMG_1.jpg").exists() && new File(rec, "20261203-101010-003/video-000.ts").exists() && new File(rec, "20261201-101010-001/video-000.mp4").exists() && new File(rec, "20261204-101010-004").exists());
        check("plus rien", Leftovers.in(rec, Collections.singleton(new File(rec, "20261205-101010-005").getPath()), now).isEmpty());
        System.out.println(bad == 0 ? "contrôle du stockage : tests OK" : bad + " echecs");
        if (bad > 0) System.exit(1);
    }
}
