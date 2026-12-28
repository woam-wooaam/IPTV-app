package fr.moniptv.core;

import java.util.HashMap;
import java.util.Map;

/** Kinds of films and series, as bits of one number. Reads the words of categories, providers and Wikidata. */
public final class Genres {
    public static final String[] NAMES = {"Action", "Aventure", "Animation", "Comédie", "Policier", "Documentaire", "Drame", "Jeunesse et famille", "Fantastique", "Science-fiction", "Horreur",
            "Thriller", "Romance", "Guerre", "Western", "Histoire", "Musique et spectacle", "Téléréalité et émissions", "Sport", "Mystère"};

    /** Beginnings of words; with "=" the whole word only. Several words: found as they are. */
    private static final String[][] WORDS = {
            {"action", "=accion", "arts martiaux", "martial", "super-heros", "superhero"}, {"aventur", "adventur"}, {"animation", "=animes", "=anime", "=animé", "manga", "dessin anim", "dessins anim", "cartoon", "animacion", "animazione", "=isekai"},
            {"comed", "humour", "comique", "comico", "sitcom", "=komodie"}, {"crime", "=crimen", "policier", "policiere", "gangster", "detective", "=polar", "=krimi", "film noir", "=noir"}, {"document", "=docu", "=docs", "newsreel", "actualites"},
            {"dram", "melodram", "telenovela", "feuilleton"}, {"famil", "jeunesse", "enfant", "=kids", "=kid", "children", "infantil", "=disney"}, {"fantas", "fantaisie"}, {"science-fiction", "science fiction", "sci-fi", "scifi", "=sf", "ciencia ficcion", "fantascienza"},
            {"horreur", "horror", "epouvante", "terror", "slasher", "zombie", "vampire"}, {"thriller", "suspens", "=triller", "espion", "=spy"}, {"romance", "romantique", "romantic", "romantico", "=amour", "telenovela"}, {"=guerre", "=war", "=guerra", "=krieg"}, {"western"},
            {"histoire", "histori", "=history", "biopic", "biograph"}, {"music", "musique", "musical", "concert", "spectacle", "theatre", "stand up", "stand-up", "=opera"},
            {"tele-realite", "telerealite", "tele realite", "=realite", "reality", "=emission", "=emissions", "talk show", "divertissement", "jeu televise", "game show", "talent show"}, {"=sport", "=sports", "=boxe", "=catch"}, {"myster"}};

    private static final Map<String, Integer> KNOWN = new HashMap<>();

    private Genres() {}

    /** "FR | ACTION & AVENTURE", "Sci-Fi, Horror". Categories repeat a lot: each text is read once. */
    public static synchronized int of(String text) {
        if (text == null || text.isEmpty()) return 0;
        Integer k = KNOWN.get(text);
        if (k != null) return k;
        // Neither has anything to do with music.
        String s = Text.fold(text).replace("soap opera", "feuilleton").replace("soap-opera", "feuilleton").replace("space opera", "science-fiction");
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

    /** "Action, Drame", at most max of them. */
    public static String text(int g, int max) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < NAMES.length && max > 0; i++) if ((g & 1 << i) != 0) { b.append(b.length() > 0 ? ", " : "").append(NAMES[i]); max--; }
        return b.toString();
    }
}
