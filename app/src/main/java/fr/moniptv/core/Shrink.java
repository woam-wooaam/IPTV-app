package fr.moniptv.core;

import java.util.ArrayList;
import java.util.List;

/** What compressing a video can bring: picture sizes, and how much each needs. */
public final class Shrink {
    public static final class Option {
        public int width, height, bitrate;
        /** Expected size of the file. */
        public long bytes;
        public String label;
    }

    private Shrink() {}

    /** Bits per second for a picture that still looks clean. H.264 needs more than HEVC for the same result. */
    static int bitrate(int width, int height, double fps, boolean hevc) {
        double b = 3_000_000 * Math.pow(width * (double) height / (1920 * 1080), 0.75) * Math.pow(Math.max(20, Math.min(60, fps)) / 25, 0.6);
        return (int) (hevc ? b : b * 1.7);
    }

    private static int round(double v, int to) { return Math.max(to, (int) Math.round(v / to) * to); }

    /** Largest first. Only what saves at least a quarter. ms: length; sound: bits per second, kept as it is; align: width and height must be multiples of it. */
    public static List<Option> options(int width, int height, double fps, long bytes, long ms, long sound, boolean hevc, int align) {
        List<Option> l = new ArrayList<>();
        if (width <= 0 || height <= 0 || ms <= 0) return l;
        // A film in 1920x800 is a 1080p film without its black bars.
        double lines = Math.max(height, width * 9 / 16.0);
        String own = lines > 1500 ? "4K" : lines > 900 ? "1080p" : lines > 650 ? "720p" : "SD";
        for (int target : new int[] {0, 1080, 720, 480}) {
            if (target > 0 && lines < target * 1.2) continue;
            double k = target == 0 ? 1 : target / lines;
            Option o = new Option();
            o.width = round(width * k, Math.max(2, align));
            o.height = round(height * k, Math.max(2, align));
            o.bitrate = bitrate(o.width, o.height, fps, hevc);
            o.bytes = (long) ((o.bitrate + sound) / 8000.0 * ms * 1.01);
            o.label = target == 0 ? "Même taille d'image (" + own + ")" : target + "p";
            if (o.bytes < bytes * 3 / 4) l.add(o);
        }
        return l;
    }
}
