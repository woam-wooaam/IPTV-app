package fr.moniptv.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Is this film or series in French? Providers often do not say: several clues are weighed. */
public final class French {
    /** LIKELY: from clues. OTHER: another language, said by the provider or heard in the video. */
    public static final int UNKNOWN = 0, OTHER = 1, SUBTITLED = 2, LIKELY = 3, YES = 4;
    public static final String[] LABELS = {"Langue inconnue", "Autre langue", "Sous-titré en français (VOSTFR)", "Français probable", "En français"};

    private static final Set<String> SUBS = new HashSet<>(Arrays.asList("VOSTFR", "VOST", "STFR", "SUBFRENCH", "VOSTF", "VOSTA")), SPOKEN = new HashSet<>(Arrays.asList("VF", "VFF", "VFI", "VFQ", "VF2", "TRUEFRENCH", "FRENCH", "FRANCAIS", "FRANCAISE", "FRANÇAIS", "FRANÇAISE"));
    /** Words that no other language writes that way, or hardly. */
    private static final Set<String> WORDS = new HashSet<>(Arrays.asList("les", "une", "aux", "dans", "avec", "qui", "sans", "chez", "pour", "cette", "nous", "vous", "leur", "leurs", "notre", "votre", "elle", "ils", "moi", "où", "deux", "trois",
            "petit", "petite", "petits", "jour", "jours", "nuit", "vie", "homme", "hommes", "femme", "femmes", "fille", "enfants", "monde", "guerre", "amour", "histoire", "retour", "roi", "reine", "dernier", "dernière", "derniere", "derniers", "très", "père", "mère", "frère", "être", "après"));
    /** Clues that need another one: they exist elsewhere too. */
    private static final Set<String> LIGHT = new HashSet<>(Arrays.asList("le", "du", "des", "et", "au", "un", "est", "sur", "ses", "mes", "mon", "ton", "ces", "je"));
    /** Category names in French that differ from the English ones. */
    private static final Set<String> SHELVES = new HashSet<>(Arrays.asList("comedie", "comedies", "policier", "policiers", "horreur", "epouvante", "jeunesse", "enfants", "guerre", "dessin", "dessins", "famille", "documentaires", "documentaire", "nouveautes", "nouveaute",
            "emissions", "spectacles", "aventure", "drame", "drames", "fantastique", "francais", "francaises", "recents", "ajouts", "annees", "telerealite"));
    /** French is spoken there, but not only. */
    private static final Set<String> SHARED = new HashSet<>(Arrays.asList("BE", "CH", "CA", "LU", "MC", "XF"));

    private French() {}

    /** Without regular expressions, which are slow on a TV box: this runs for tens of thousands of titles. */
    static List<String> words(String s) {
        List<String> l = new ArrayList<>();
        int from = -1;
        for (int i = 0; i <= s.length(); i++) {
            boolean in = i < s.length() && Character.isLetterOrDigit(s.charAt(i));
            if (in && from < 0) from = i;
            else if (!in && from >= 0) { l.add(s.substring(from, i)); from = -1; }
        }
        return l;
    }

    /** Categories repeat: for each, what its tags say, plus 8 when its name is in French. */
    private static final Map<String, Integer> GROUPS = new HashMap<>();

    private static int group(String g) {
        synchronized (GROUPS) {
            Integer k = GROUPS.get(g);
            if (k != null) return k;
            int v = tags(g);
            for (String w : words(Text.fold(g))) if (SHELVES.contains(w)) { v |= 8; break; }
            if (GROUPS.size() > 5000) GROUPS.clear();
            GROUPS.put(g, v);
            return v;
        }
    }

    /** "l'homme", "d'ailleurs", "qu'elle": a letter alone, or qu, before an apostrophe. */
    private static boolean elision(String f) {
        for (int i = f.indexOf('\''); i > 0; i = f.indexOf('\'', i + 1)) {
            if (i + 1 >= f.length() || !Character.isLetter(f.charAt(i + 1))) continue;
            int start = f.charAt(i - 1) == 'u' && i > 1 && f.charAt(i - 2) == 'q' ? i - 2 : "ldcjns".indexOf(f.charAt(i - 1)) >= 0 ? i - 1 : -1;
            if (start == 0 || start > 0 && !Character.isLetter(f.charAt(start - 1))) return true;
        }
        return false;
    }

    private static int tags(String s) {
        int found = UNKNOWN;
        for (String w : words(s)) {
            if (w.length() < 2 || w.length() > 11) continue;
            String u = w.toUpperCase(Locale.ROOT);
            boolean loud = u.equals(w); // "vf" in lower case may be anything
            if (SUBS.contains(u)) return SUBTITLED;
            if (loud && SPOKEN.contains(u) || u.equals("FRENCH") || u.equals("TRUEFRENCH")) found = YES;
            else if (loud && u.equals("MULTI") && found == UNKNOWN) found = LIKELY;
        }
        return found;
    }

    /** True for a title written in French. */
    static boolean title(String s) {
        String f = s.toLowerCase(Locale.ROOT).replace('’', '\'');
        int n = 0;
        if (elision(f)) n++;
        for (int i = 0; i < f.length(); i++) if (f.charAt(i) == 'œ') n += 2; else if ("èêçûîà".indexOf(f.charAt(i)) >= 0) { n++; break; }
        boolean english = false;
        for (String w : words(f)) {
            if (WORDS.contains(w)) n += 2; else if (LIGHT.contains(w)) n++;
            if (w.equals("the") || w.equals("of") || w.equals("and")) english = true;
        }
        return n >= 2 && !english;
    }

    private static boolean foreign(String s) {
        int other = 0, latin = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!Character.isLetter(c)) continue;
            if (c < 0x250) latin++; else other++;
        }
        return other > latin;
    }

    /**
     * info: from Catalog, or null. heard: from Catalog.heard().
     * bare: the title without tags.
     */
    public static int of(Channel c, String bare, Catalog.Info info, int heard) {
        int name = tags(c.name);
        if (heard == Catalog.SAID_YES || heard == Catalog.HEARD_YES) return YES;
        if (heard == Catalog.SAID_NO) return name == SUBTITLED ? SUBTITLED : OTHER;
        if (name == SUBTITLED || name == YES) return name;
        int shelf = UNKNOWN;
        boolean ours = false;
        for (String g : c.groups) {
            int v = group(g), t = v & 7;
            ours |= (v & 8) != 0;
            if (t == SUBTITLED) shelf = SUBTITLED; else if (shelf != SUBTITLED) shelf = Math.max(shelf, t);
        }
        if (shelf == SUBTITLED || shelf == YES) return shelf;
        boolean shared = false;
        if (c.countries.length > 0) {
            if (c.inCountry("FR")) return YES;
            for (String k : c.countries) shared |= SHARED.contains(k);
            if (!shared) return OTHER;
        }
        // Said by the video, after what the provider says: dubbed films often keep the mark of the original sound.
        if (heard == Catalog.HEARD_NO) return OTHER;
        if (name == LIKELY || shelf == LIKELY) return LIKELY;
        if (foreign(bare)) return OTHER;
        if (info != null && info.titles == Catalog.FRENCH_TITLE || info != null && info.language.equals("fr")) return LIKELY;
        if (title(bare)) return LIKELY;
        // An English title proves nothing: many dubbed films keep it.
        return ours ? LIKELY : UNKNOWN;
    }

    /** Where nearly everything known of a category is in French, the rest is too. Works on Channel.french. */
    public static void spread(List<Channel> l) {
        Map<String, int[]> seen = new HashMap<>();
        for (Channel c : l) for (String g : c.groups) {
            int[] n = seen.get(g);
            if (n == null) seen.put(g, n = new int[2]);
            if (c.french >= LIKELY) n[0]++; else if (c.french != UNKNOWN) n[1]++;
        }
        for (Channel c : l) if (c.french == UNKNOWN) for (String g : c.groups) {
            int[] n = seen.get(g);
            if (n[0] >= 5 && n[0] >= n[1] * 9) { c.french = LIKELY; break; }
        }
    }
}
