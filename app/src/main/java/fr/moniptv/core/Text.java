package fr.moniptv.core;

import java.text.Normalizer;
import java.util.Locale;

public final class Text {
    private Text() {}

    /** Lower case without accents, for searching and matching. */
    public static String fold(String s) {
        boolean ascii = true;
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) > 127) { ascii = false; break; }
        String l = s.toLowerCase(Locale.ROOT);
        if (ascii) return l;
        String d = Normalizer.normalize(l, Normalizer.Form.NFD);
        StringBuilder b = new StringBuilder(d.length());
        for (int i = 0; i < d.length(); i++) {
            char c = d.charAt(i);
            if (Character.getType(c) != Character.NON_SPACING_MARK) b.append(c == '’' ? '\'' : c);
        }
        return b.toString();
    }

    /** "v1.2-build3" gives 3; anything else -1. */
    public static int buildNumber(String tag) {
        int i = tag.lastIndexOf("-build");
        try { return i < 0 ? -1 : Integer.parseInt(tag.substring(i + 6)); } catch (NumberFormatException e) { return -1; }
    }

    public static String size(long bytes) {
        if (bytes >= 1_000_000_000L) return String.format(Locale.FRENCH, "%.1f Go", bytes / 1e9);
        if (bytes >= 1_000_000L) return String.format(Locale.FRENCH, "%.0f Mo", bytes / 1e6);
        return String.format(Locale.FRENCH, "%.0f ko", bytes / 1e3);
    }

    public static String clock(long ms) {
        long s = Math.max(0, ms / 1000);
        long h = s / 3600, m = s / 60 % 60;
        s %= 60;
        return h > 0 ? String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s) : String.format(Locale.ROOT, "%02d:%02d", m, s);
    }
}
