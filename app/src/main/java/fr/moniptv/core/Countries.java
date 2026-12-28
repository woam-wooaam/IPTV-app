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
    private static final Set<String> NOT_A_PREFIX = new HashSet<>(Arrays.asList("TV", "SD", "AD", "PM"));
    private static final Map<String, String> BY_NAME = new HashMap<>();
    private static final Map<String, String> ISO3 = new HashMap<>();
    /** Longest names first, so that "south korea" wins over a shorter name inside it. */
    private static final List<String> LONG_NAMES = new ArrayList<>();

    static {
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
            "maghreb", "", "georgia", "GE", "chine", "CN", "china", "CN", "belgie", "BE", "suisse", "CH", "swiss", "CH"};
        for (int i = 0; i < aliases.length; i += 2) if (!aliases[i + 1].isEmpty()) BY_NAME.put(aliases[i], aliases[i + 1]);
        for (String n : BY_NAME.keySet()) if (n.length() >= 4 && !n.equals("chad")) LONG_NAMES.add(n);
        Collections.sort(LONG_NAMES, (a, b) -> b.length() != a.length() ? b.length() - a.length() : a.compareTo(b));
    }

    private static final String[] NONE = new String[0];
    private static final Map<String, String> LABELS = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<String, String[]> single = new HashMap<>();
    private final Map<String, String> groupCache = new HashMap<>();

    /** Order of trust: explicit country, channel id suffix, category name, prefix in the title. */
    public String[] detect(String tvgCountry, String tvgId, String group, String name) {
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
            if (out.size() == 1) return one(out.get(0));
            if (!out.isEmpty()) return out.toArray(new String[0]);
        }
        if (tvgId != null) {
            int at = tvgId.indexOf('@');
            String id = at >= 0 ? tvgId.substring(0, at) : tvgId;
            int dot = id.lastIndexOf('.');
            if (dot > 0 && id.length() - dot == 3) {
                String c = code(id.substring(dot + 1));
                if (c != null && !c.equals("TV")) return one(c);
            }
        }
        String c = "";
        if (group != null && !group.isEmpty()) {
            c = groupCache.get(group);
            if (c == null) {
                c = fromText(group, true);
                groupCache.put(group, c);
            }
        }
        if (c.isEmpty() && name != null) c = fromText(name, false);
        return c.isEmpty() ? NONE : one(c);
    }

    private String[] one(String c) {
        String[] a = single.get(c);
        if (a == null) single.put(c, a = new String[] {c});
        return a;
    }

    static String code(String s) {
        String u = s.trim().toUpperCase(Locale.ROOT);
        if (u.equals("UK")) return "GB";
        if (u.equals("XK")) return "XK";
        if (u.length() == 2) return ISO.contains(u) ? u : null;
        return u.length() == 3 ? ISO3.get(u) : null;
    }

    /** "FR | Sport", "|FR| Sport", "[FR] Sport", "FR: TF1", "FR - TF1", "News (ES)", "VOD Italy". */
    private static String fromText(String s, boolean names) {
        int i = 0, n = s.length();
        while (i < n && " |[(•★-#".indexOf(s.charAt(i)) >= 0) i++;
        int j = i;
        while (j < n && s.charAt(j) >= 'A' && s.charAt(j) <= 'Z') j++;
        if (j - i == 2 || j - i == 3) {
            int k = j;
            while (k < n && s.charAt(k) == ' ') k++;
            boolean dash = k < n && (s.charAt(k) == '-' || s.charAt(k) == '–') && k > j;
            if (k < n && (dash || "|:])┃▎➾•".indexOf(s.charAt(k)) >= 0)) {
                String tag = s.substring(i, j), c = code(tag);
                if (c != null && !NOT_A_PREFIX.contains(tag) && !tag.equals("AND")) return c;
            }
        }
        if (!names) return "";
        String f = Text.fold(s).trim();
        String exact = BY_NAME.get(f);
        if (exact != null) return exact;
        if (s.endsWith(")") && s.length() > 4 && s.charAt(s.length() - 4) == '(') {
            String c = code(s.substring(s.length() - 3, s.length() - 1));
            if (c != null) return c;
        }
        for (String name : LONG_NAMES) {
            int p = f.indexOf(name);
            if (p >= 0 && (p == 0 || !Character.isLetter(f.charAt(p - 1)))
                    && (p + name.length() == f.length() || !Character.isLetter(f.charAt(p + name.length())))) return BY_NAME.get(name);
        }
        return "";
    }

    public static String label(String code) {
        String known = LABELS.get(code);
        if (known != null) return known;
        String n = code.equals("XK") ? "Kosovo" : new Locale("", code).getDisplayCountry(Locale.FRENCH);
        if (n.isEmpty()) n = code;
        LABELS.put(code, n);
        return n;
    }

    public static String flag(String code) {
        if (code.length() != 2) return "";
        return new String(Character.toChars(0x1F1E6 + code.charAt(0) - 'A')) + new String(Character.toChars(0x1F1E6 + code.charAt(1) - 'A'));
    }
}
