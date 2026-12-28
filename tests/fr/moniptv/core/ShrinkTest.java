package fr.moniptv.core;

import java.util.List;

public class ShrinkTest {
    static int bad;
    static void check(String what, boolean ok) { if (!ok) { bad++; System.out.println("ECHEC " + what); } }
    static String s(List<Shrink.Option> l) { StringBuilder b = new StringBuilder(); for (Shrink.Option o : l) b.append(o.width).append('x').append(o.height).append(' '); return b.toString().trim(); }

    public static void main(String[] a) {
        long h = 3_600_000;
        List<Shrink.Option> l = Shrink.options(1920, 1080, 25, 3_600_000_000L, h, 192_000, true, 2);
        check("1080p : " + s(l), s(l).equals("1920x1080 1280x720 854x480"));
        check("environ 1,4 Go : " + l.get(0).bytes, l.get(0).bytes > 1_300_000_000L && l.get(0).bytes < 1_600_000_000L);
        check("de plus en plus petit", l.get(1).bytes < l.get(0).bytes && l.get(2).bytes < l.get(1).bytes && l.get(2).bytes > 300_000_000L);
        check("H.264 plus gros", Shrink.options(1920, 1080, 25, 9_000_000_000L, h, 0, false, 2).get(0).bytes > Shrink.options(1920, 1080, 25, 9_000_000_000L, h, 0, true, 2).get(0).bytes);
        check("cinéma large", s(Shrink.options(1920, 800, 24, 4_000_000_000L, h, 0, true, 2)).equals("1920x800 1280x534 854x356"));
        check("alignement 16", s(Shrink.options(1920, 1080, 25, 4_000_000_000L, h, 0, true, 16)).equals("1920x1088 1280x720 848x480"));
        check("déjà petit : rien", Shrink.options(1920, 1080, 25, 700_000_000L, h, 128_000, true, 2).size() == 1 && Shrink.options(720, 576, 25, 400_000_000L, h, 128_000, true, 2).isEmpty());
        check("4K", s(Shrink.options(3840, 2160, 24, 20_000_000_000L, h, 0, true, 2)).equals("3840x2160 1920x1080 1280x720 854x480"));
        check("inconnu", Shrink.options(0, 0, 0, 1, 0, 0, true, 2).isEmpty());
        System.out.println(bad == 0 ? "choix de compression : tests OK" : bad + " echecs");
    }
}
