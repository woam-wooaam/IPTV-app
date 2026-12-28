package fr.moniptv.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Works out which country an entry belongs to and names countries in French. */
public final class Countries {
    private static final Set<String> ISO = new HashSet<>(Arrays.asList(Locale.getISOCountries()));
    /** Two-letter tags that providers use for something other than a country. */
    private static final Set<String> NOT_A_TAG = new HashSet<>(Arrays.asList("TV", "SD", "AD", "PM", "TF", "CC", "IO", "HM", "BV", "AQ", "UM", "NU", "TK", "PN", "GS",
            "CX", "NF", "SJ", "EH", "AND", "ARE", "ARM", "GIN", "GUM", "PER", "SUR", "TON", "PAN", "CAN", "CUB"));
    /** Tags that providers use with another meaning than the ISO code, and usual abbreviations. X codes are regions or languages. */
    private static final Map<String, String> TAGS = new HashMap<>();
    /** Regions and languages offered next to the countries. */
    private static final Map<String, String> REGIONS = new HashMap<>();
    /** Tags safe enough to be recognised in a category without any separator, as in "FR FILMS" or "SPORT FR". */
    private static final Set<String> COMMON = new HashSet<>(Arrays.asList("FR", "UK", "GB", "US", "USA", "DE", "ES", "IT", "PT", "NL", "CH", "CA", "TR", "PL", "RO", "RU", "GR", "DZ", "TN",
            "EG", "BR", "SE", "DK", "FI", "HU", "CZ", "BG", "RS", "HR", "UA", "AR", "EN", "VF", "VFF", "VFQ", "VOSTFR", "BE", "MA", "AFR", "LAT", "EXYU"));
    private static final Map<String, String> BY_NAME = new HashMap<>();
    private static final Map<String, String> ISO3 = new HashMap<>();
    /** Longest names first, so that "south korea" wins over a shorter name inside it. */
    private static final List<String> LONG_NAMES = new ArrayList<>();

    static {
        String[] tags = {"UK", "GB", "SP", "ES", "SPA", "ES", "GER", "DE", "ALL", "", "POR", "PT", "NED", "NL", "HOL", "NL", "SUI", "CH", "SWI", "CH", "DEN", "DK", "DAN", "DK", "GRE", "GR",
            "BUL", "BG", "CRO", "HR", "ALG", "DZ", "ROM", "RO", "QC", "CA", "CAN", "CA", "SW", "SE", "VF", "FR", "VFF", "FR", "VFQ", "CA", "VFI", "FR", "VOSTFR", "FR", "VOST", "FR", "FRENCH", "FR", "TRUEFRENCH", "FR",
            "AR", "XA", "ARA", "XA", "ARAB", "XA", "EN", "XE", "ENG", "XE", "AF", "XF", "AFR", "XF", "LA", "XL", "LAT", "XL", "LATINO", "XL", "EXYU", "XY", "YU", "XY", "KU", "XU", "KURD", "XU"};
        for (int i = 0; i < tags.length; i += 2) TAGS.put(tags[i], tags[i + 1]);
        String[] regions = {"XA", "Monde arabe", "XE", "Anglais", "XF", "Afrique", "XL", "Amérique latine", "XY", "Ex-Yougoslavie", "XU", "Kurde"};
        for (int i = 0; i < regions.length; i += 2) REGIONS.put(regions[i], regions[i + 1]);
        for (String c : ISO) {
            Locale l = new Locale("", c);
            for (Locale in : new Locale[] {Locale.ENGLISH, Locale.FRENCH}) {
                String n = Text.fold(l.getDisplayCountry(in));
                if (n.length() > 2) BY_NAME.put(n, c);
            }
            try { ISO3.put(l.getISO3Country(), c); } catch (RuntimeException ignored) { }
        }
        String[] aliases = {
            "usa", "US", "united states of america", "US", "etats unis", "US", "england", "GB", "britain", "GB", "great britain", "GB",
            "angleterre", "GB", "scotland", "GB", "wales", "GB", "korea", "KR", "south korea", "KR", "coree", "KR", "coree du sud", "KR",
            "north korea", "KP", "coree du nord", "KP", "turkey", "TR", "turkiye", "TR", "emirates", "AE", "emirats", "AE", "uae", "AE",
            "czech republic", "CZ", "republique tcheque", "CZ", "czech", "CZ", "north macedonia", "MK", "macedonia", "MK", "macedoine", "MK",
            "bosnia", "BA", "bosnie", "BA", "bosnia and herzegovina", "BA", "russia", "RU", "russie", "RU", "vietnam", "VN", "viet nam", "VN",
            "ivory coast", "CI", "cote d'ivoire", "CI", "rdc", "CD", "congo kinshasa", "CD", "dr congo", "CD", "congo brazzaville", "CG",
            "holland", "NL", "hollande", "NL", "trinidad", "TT", "macau", "MO", "macao", "MO", "hong kong", "HK", "palestine", "PS",
            "syria", "SY", "syrie", "SY", "iran", "IR", "moldova", "MD", "moldavie", "MD", "taiwan", "TW", "kosovo", "XK", "vatican", "VA",
            "deutschland", "DE", "espana", "ES", "italia", "IT", "brasil", "BR", "polska", "PL", "romana", "RO", "nederland", "NL",
            "french", "FR", "francais", "FR", "francaise", "FR", "arabic", "XA", "arabe", "XA", "arab", "XA", "العربية", "XA", "عربي", "XA", "turkish", "TR", "turc", "TR", "turk", "TR", "italian", "IT", "italien", "IT", "italiano", "IT",
            "german", "DE", "deutsch", "DE", "allemand", "DE", "spanish", "ES", "espagnol", "ES", "espanol", "ES", "english", "XE", "anglais", "XE", "polish", "PL", "polonais", "PL", "dutch", "NL", "neerlandais", "NL",
            "portuguese", "PT", "portugais", "PT", "portugues", "PT", "russian", "RU", "russe", "RU", "romanian", "RO", "roumain", "RO", "albanian", "AL", "shqip", "AL", "greek", "GR", "grec", "GR", "hindi", "IN", "indian", "IN", "indien", "IN",
            "belgian", "BE", "belge", "BE", "quebec", "CA", "africa", "XF", "afrique", "XF", "african", "XF", "africain", "XF", "latino", "XL", "latin", "XL", "latam", "XL", "ex-yu", "XY", "exyu", "XY", "ex yu", "XY", "kurdish", "XU", "kurde", "XU",
            "swedish", "SE", "danish", "DK", "norwegian", "NO", "finnish", "FI", "hungarian", "HU", "bulgarian", "BG", "serbian", "RS", "croatian", "HR", "ukrainian", "UA", "persian", "IR", "farsi", "IR", "georgia", "GE", "chine", "CN", "china", "CN", "belgie", "BE", "suisse", "CH", "swiss", "CH"};
        for (int i = 0; i < aliases.length; i += 2) if (!aliases[i + 1].isEmpty()) BY_NAME.put(aliases[i], aliases[i + 1]);
        for (String n : BY_NAME.keySet()) if (n.length() >= 4 && !n.equals("chad") && !n.equals("oman") && !n.equals("mali") && !n.equals("niue") && !n.equals("jersey")) LONG_NAMES.add(n);
        Collections.sort(LONG_NAMES, (a, b) -> b.length() != a.length() ? b.length() - a.length() : a.compareTo(b));
    }

    private static final String[] NONE = new String[0];
    private static final Map<String, String> LABELS = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<String, String[]> single = new HashMap<>();
    private final Map<String, String> groupCache = new HashMap<>();

    /**
     * Order of trust: country given by the playlist; then the tag of the category or title together
     * with the end of the channel id, since "BE | TF1" (id TF1.fr) belongs to both; then the language.
     */
    public String[] detect(String tvgCountry, String tvgLanguage, String tvgId, String group, String name) {
        if (tvgCountry != null && !tvgCountry.trim().isEmpty()) {
            List<String> out = new ArrayList<>();
            for (String p : tvgCountry.split("[;,|/ ]+")) {
                String c = code(p);
                if (c != null && !out.contains(c)) out.add(c);
            }
            if (out.isEmpty()) {
                String c = BY_NAME.get(Text.fold(tvgCountry.trim()));
                if (c != null) out.add(c);
            }
            // "AR" is Argentina in the standard, but many providers write it for Arabic.
            if (out.size() == 1 && out.get(0).equals("AR") && (arabic(group) || arabic(name))) return one("XA");
            if (out.size() == 1) return one(out.get(0));
            if (!out.isEmpty()) return out.toArray(new String[0]);
        }
        String id = "";
        if (tvgId != null) {
            int at = tvgId.indexOf('@');
            String t = at >= 0 ? tvgId.substring(0, at) : tvgId;
            int dot = t.lastIndexOf('.');
            if (dot > 0 && t.length() - dot == 3) {
                String c = code(t.substring(dot + 1));
                if (c != null && !c.equals("TV")) id = c;
            }
        }
        String tag = category(group);
        if (tag.isEmpty() && name != null) tag = title(name);
        if (tag.isEmpty() && id.isEmpty() && tvgLanguage != null) {
            String c = BY_NAME.get(Text.fold(tvgLanguage.split("[;,|/]")[0].trim()));
            if (c != null) tag = c;
        }
        if (tag.isEmpty() && id.isEmpty() && name != null && (name.contains("FRENCH") || name.contains("VOSTFR") || name.endsWith(" VF") || name.contains("[VF]") || name.contains("(VF)"))) tag = "FR";
        if (tag.isEmpty()) return id.isEmpty() ? NONE : one(id);
        return id.isEmpty() || id.equals(tag) ? one(tag) : new String[] {tag, id};
    }

    private static boolean arabic(String s) {
        if (s == null) return false;
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) >= 0x600 && s.charAt(i) < 0x700) return true;
        return Text.fold(s).contains("arab");
    }

    /** Country or language written in a title, or an empty text. */
    public static String ofTitle(String title) { return title(title); }

    /** Shared one-element array. */
    public String[] one(String c) {
        String[] a = single.get(c);
        if (a == null) single.put(c, a = new String[] {c});
        return a;
    }

    public String category(String group) {
        if (group == null || group.isEmpty()) return "";
        String c = groupCache.get(group);
        if (c == null) groupCache.put(group, c = categoryText(group));
        return c;
    }

    static String code(String s) {
        String u = s.trim().toUpperCase(Locale.ROOT);
        if (u.equals("UK")) return "GB";
        if (u.equals("XK")) return "XK";
        if (u.length() == 2) return ISO.contains(u) ? u : null;
        return u.length() == 3 ? ISO3.get(u) : null;
    }

    private static String tag(String t) {
        String c = TAGS.get(t);
        if (c != null) return c;
        if (NOT_A_TAG.contains(t)) return "";
        c = code(t);
        return c == null ? "" : c;
    }

    /** The code hidden in a flag emoji, or an empty text. */
    private static String flagIn(String s) {
        for (int i = 0; i + 3 < s.length(); i++) {
            if (s.charAt(i) != '\uD83C') continue; // both letters of a flag start with this half
            int a = s.codePointAt(i) - 0x1F1E6, b = s.charAt(i + 2) == '\uD83C' ? s.codePointAt(i + 2) - 0x1F1E6 : -1;
            if (a < 0 || a > 25 || b < 0 || b > 25) continue;
            String c = code("" + (char) ('A' + a) + (char) ('A' + b));
            if (c != null) return c;
        }
        return "";
    }

    private static final String SEPARATORS = "|:[](){}┃▎│•★●►▶»>/\\,–—";

    private static boolean separator(String s, int i) {
        char c = s.charAt(i);
        return SEPARATORS.indexOf(c) >= 0 || c == '-' && (i > 0 && s.charAt(i - 1) == ' ' || i + 1 < s.length() && s.charAt(i + 1) == ' ');
    }

    private static boolean upper(String t) {
        for (int i = 0; i < t.length(); i++) if (t.charAt(i) < 'A' || t.charAt(i) > 'Z') return false;
        return !t.isEmpty();
    }

    /** Titles: only what stands before the first separator, "FR | TF1", "[FR] TF1", "4K-FR - TF1", "FR FHD: TF1". */
    private static String title(String s) {
        String c = flagIn(s);
        if (!c.isEmpty()) return c;
        int i = 0, n = s.length();
        while (i < n && (s.charAt(i) == ' ' || separator(s, i))) i++;
        int j = i;
        while (j < n && j - i < 12 && !separator(s, j)) j++;
        if (j >= n || !separator(s, j) || j == i) return "";
        String head = s.substring(i, j).trim();
        if (upper(head) && head.length() <= 4) return tag(head);
        if (head.indexOf(' ') < 0 && head.indexOf('-') < 0) return "";
        for (String t : head.split("[ -]+")) {
            if (t.length() > 4) return "";
            if (COMMON.contains(t)) c = tag(t);
        }
        return c;
    }

    /** Categories: "EU | FR | SPORT", "VOD - FR", "FRANCE HD", "FR FILMS", "Films français", "News (ES)". */
    private static String categoryText(String s) {
        String c = flagIn(s);
        if (!c.isEmpty()) return c;
        int from = 0;
        boolean split = false;
        for (int i = 0; i <= s.length(); i++) {
            if (i < s.length() && !separator(s, i)) continue;
            if (i < s.length()) split = true;
            String t = s.substring(from, i).trim();
            from = i + 1;
            if (split && t.length() >= 2 && t.length() <= 6 && upper(t)) {
                c = tag(t);
                if (!c.isEmpty()) return c;
            }
        }
        String f = Text.fold(s).trim(), exact = BY_NAME.get(f);
        if (exact != null) return exact;
        for (String name : LONG_NAMES) {
            int p = f.indexOf(name);
            if (p >= 0 && (p == 0 || !Character.isLetter(f.charAt(p - 1)))
                    && (p + name.length() == f.length() || !Character.isLetter(f.charAt(p + name.length())))) return BY_NAME.get(name);
        }
        String[] w = s.trim().split("[^\\p{L}\\p{N}]+");
        for (int i = 0; i < w.length; i++) {
            if (!COMMON.contains(w[i]) || w[i].equals("BE") && i + 1 < w.length && w[i + 1].equalsIgnoreCase("in")) continue;
            // A two-letter word in the middle is too often an ordinary word.
            if (w.length > 1 && (i == 0 || i == w.length - 1 || w[i].startsWith("V") || w[i].equals("FR"))) return tag(w[i]);
        }
        return w.length == 1 && COMMON.contains(w[0]) ? tag(w[0]) : "";
    }

    public static String label(String code) {
        String known = LABELS.get(code);
        if (known != null) return known;
        String n = REGIONS.containsKey(code) ? REGIONS.get(code) : code.equals("XK") ? "Kosovo" : new Locale("", code).getDisplayCountry(Locale.FRENCH);
        if (n.isEmpty()) n = code;
        LABELS.put(code, n);
        return n;
    }

    public static String flag(String code) {
        if (code.length() != 2) return "";
        if (REGIONS.containsKey(code)) return "\uD83C\uDF10"; // globe
        return new String(Character.toChars(0x1F1E6 + code.charAt(0) - 'A')) + new String(Character.toChars(0x1F1E6 + code.charAt(1) - 'A'));
    }
}
