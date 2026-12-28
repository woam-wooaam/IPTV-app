package fr.moniptv.core;

import java.util.HashMap;
import java.util.Map;

/** Kinds of films and series, as bits of one number. Reads the words of categories and providers, and TMDB's numbers. */
public final class Genres {
    public static final String[] NAMES = {"Action", "Aventure", "Animation", "Comédie", "Policier", "Documentaire", "Drame", "Jeunesse et famille", "Fantastique", "Science-fiction", "Horreur",
            "Thriller", "Romance", "Guerre", "Western", "Histoire", "Musique et spectacle", "Téléréalité et émissions", "Sport", "Mystère"};

    /** Beginnings of words; with "=" the whole word only. Several words: found as they are. */
    private static final String[][] WORDS = {
            {"action", "=accion", "arts martiaux", "martial"}, {"aventur", "adventur"}, {"animation", "=animes", "=anime", "=animé", "manga", "dessin anim", "dessins anim", "cartoon", "animacion", "animazione"},
            {"comed", "humour", "comique", "comico", "sitcom", "=komodie"}, {"crime", "=crimen", "policier", "policiere", "gangster", "detective", "=polar", "=krimi"}, {"document", "=docu", "=docs"},
            {"dram"}, {"famil", "jeunesse", "enfant", "=kids", "=kid", "children", "infantil", "=disney"}, {"fantas", "fantaisie"}, {"science-fiction", "science fiction", "sci-fi", "scifi", "=sf", "ciencia ficcion", "fantascienza"},
            {"horreur", "horror", "epouvante", "terror"}, {"thriller", "suspens", "=triller"}, {"romance", "romantique", "romantic", "romantico", "=amour"}, {"=guerre", "=war", "=guerra", "=krieg"}, {"western"},
            {"histoire", "histori", "=history", "biopic", "biograph"}, {"music", "musique", "musical", "concert", "spectacle", "theatre", "stand up", "stand-up", "=opera"},
            {"tele-realite", "telerealite", "tele realite", "=realite", "reality", "=emission", "=emissions", "talk show", "divertissement"}, {"=sport", "=sports", "=boxe", "=catch"}, {"myster"}};

    private static final int[] TMDB = {28, 0, 12, 1, 16, 2, 35, 3, 80, 4, 99, 5, 18, 6, 10751, 7, 14, 8, 878, 9, 27, 10, 53, 11, 10749, 12, 10752, 13, 37, 14, 36, 15, 10402, 16, 9648, 19, 10762, 7, 10764, 17, 10766, 6, 10767, 17};
    private static final Map<String, Integer> KNOWN = new HashMap<>();

    private Genres() {}

    /** "FR | ACTION & AVENTURE", "Sci-Fi, Horror". Categories repeat a lot: each text is read once. */
    public static synchronized int of(String text) {
        if (text == null || text.isEmpty()) return 0;
        Integer k = KNOWN.get(text);
        if (k != null) return k;
        String s = Text.fold(text);
        int g = 0;
        for (int i = 0; i < WORDS.length; i++) for (String w : WORDS[i]) if (has(s, w)) { g |= 1 << i; break; }
        if (KNOWN.size() > 5000) KNOWN.clear();
        KNOWN.put(text, g);
        return g;
    }

    private static boolean has(String s, String w) {
        boolean whole = w.startsWith("=");
        if (whole) w = w.substring(1);
        for (int i = s.indexOf(w); i >= 0; i = s.indexOf(w, i + 1)) {
            int e = i + w.length();
            if ((i == 0 || !Character.isLetterOrDigit(s.charAt(i - 1))) && (!whole || e == s.length() || !Character.isLetterOrDigit(s.charAt(e)))) return true;
        }
        return false;
    }

    public static int tmdb(int id) {
        for (int i = 0; i < TMDB.length; i += 2) if (TMDB[i] == id) return 1 << TMDB[i + 1];
        return id == 10759 ? 3 : id == 10765 ? 1 << 8 | 1 << 9 : id == 10768 ? 1 << 13 : 0;
    }

    /** "Action, Drame", at most max of them. */
    public static String text(int g, int max) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < NAMES.length && max > 0; i++) if ((g & 1 << i) != 0) { b.append(b.length() > 0 ? ", " : "").append(NAMES[i]); max--; }
        return b.toString();
    }
}
