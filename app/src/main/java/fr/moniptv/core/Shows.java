package fr.moniptv.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Playlists list every episode separately; this gathers them into one entry per series. */
public final class Shows {
    private Shows() {}

    public static List<Channel> group(List<Channel> all) {
        Map<String, Channel> shows = new LinkedHashMap<>(), byStart = new HashMap<>();
        int[] mark = new int[3];
        for (Channel c : all) {
            if (c.type != Channel.SERIES) continue;
            // Episodes of a series share the text before "S01E02": read it once, regular expressions are slow on a TV box.
            String start = null;
            Titles t;
            if (Titles.mark(c.name, mark)) {
                start = c.name.substring(0, mark[0]);
                c.season = mark[1];
                c.episode = mark[2];
                Channel known = byStart.get(start);
                if (known != null) { add(known, c); continue; }
                t = Titles.parse(start.indexOf(' ') < 0 ? start.replace('.', ' ') : start);
            } else {
                t = Titles.parse(c.name);
                c.season = t.season;
                c.episode = t.episode;
            }
            String key = key(t);
            Channel s = shows.get(key);
            if (s == null) {
                s = new Channel();
                s.type = Channel.SERIES;
                s.name = t.year > 0 ? t.title + " (" + t.year + ")" : t.title;
                s.url = "series:" + key;
                s.auth = c.auth;
                s.episodes = new ArrayList<>();
                shows.put(key, s);
            }
            add(s, c);
            if (start != null) byStart.put(start, s);
        }
        for (Channel s : shows.values()) {
            Collections.sort(s.episodes, (a, b) -> a.season != b.season ? a.season - b.season : a.episode - b.episode);
            versions(s.episodes);
        }
        return new ArrayList<>(shows.values());
    }

    private static String key(Titles t) { return Titles.key(t.title) + (t.year > 0 ? "-" + t.year : ""); }

    /** Same text for the same film or episode, whatever its language tag or quality. Null for a live channel or a whole series. */
    public static String id(Channel c) {
        if (c.type == Channel.LIVE || c.episodes != null || c.copies != null) return null;
        if (c.recordId == null) {
            // Without a number, only the exact name tells two episodes apart.
            c.recordId = c.type == Channel.MOVIE ? id(c.name) : c.show != null && c.episode > 0 ? c.show + "|" + c.season + "|" + c.episode : c.show == null ? id(c.name) : exact(c.name);
        }
        return c.recordId;
    }

    /** Known from an earlier start. */
    public static void id(Channel c, String id) { c.recordId = id; }

    /** Every id under which a recording with this title may be looked for. */
    public static String[] ids(String title) {
        int at = title.endsWith("]") ? title.lastIndexOf(" [") : -1; // the version, added when recording
        return at <= 0 ? new String[] {id(title), exact(title)} : new String[] {id(title), exact(title), id(title.substring(0, at)), exact(title.substring(0, at))};
    }

    private static String exact(String name) { return "=" + Text.fold(name).trim(); }

    private static String id(String name) {
        int[] mark = new int[3];
        if (Titles.mark(name, mark)) {
            String start = name.substring(0, mark[0]);
            return "series:" + key(Titles.parse(start.indexOf(' ') < 0 ? start.replace('.', ' ') : start)) + "|" + mark[1] + "|" + mark[2];
        }
        Titles t = Titles.parse(name);
        if (t.episode > 0) return "series:" + key(t) + "|" + t.season + "|" + t.episode;
        return t.season > 0 ? exact(name) : "film:" + key(t);
    }

    private static void add(Channel s, Channel c) {
        if (s.logo.isEmpty()) s.logo = c.logo;
        if (s.countries != c.countries) s.countries = join(s.countries, c.countries);
        if (s.groups != c.groups) s.groups = join(s.groups, c.groups);
        c.show = s.url;
        s.episodes.add(c);
    }

    // ---- Versions: the same episode in French and in Arabic, in 4K and in HD... ----

    private static boolean same(Channel a, Channel b) { return a.type == Channel.MOVIE && b.type == Channel.MOVIE || a.episode > 0 && a.season == b.season && a.episode == b.episode; }

    /** End of the run of lines that stand for the same episode. */
    private static int run(List<Channel> l, int from) {
        int to = from + 1;
        while (to < l.size() && same(l.get(from), l.get(to))) to++;
        return to;
    }

    /** Names the versions of a series, sorted by season and episode. Does nothing when there is only one. */
    static void versions(List<Channel> l) {
        // The same address twice is one episode listed in two categories.
        boolean twice = false, again = false;
        List<Channel> kept = new ArrayList<>(l.size());
        for (int i = 0, end; i < l.size(); i = end) {
            end = run(l, i);
            if (end - i == 1) { kept.add(l.get(i)); continue; }
            Map<String, Channel> seen = new LinkedHashMap<>();
            for (Channel c : l.subList(i, end)) {
                Channel first = seen.get(c.url);
                if (first == null) seen.put(c.url, c);
                else if (first.countries.length == 0) first.countries = c.countries;
            }
            again |= seen.size() < end - i;
            twice |= seen.size() > 1;
            kept.addAll(seen.values());
        }
        if (again) {
            l.clear();
            l.addAll(kept);
        }
        Set<String> places = new LinkedHashSet<>();
        for (Channel c : l) if (c.countries.length > 0) places.add(c.country());
        for (Channel c : l) c.version = null;
        if (!twice && places.size() < 2) return;

        String[] key = new String[l.size()];
        Arrays.fill(key, "");
        for (int step = 0; step < 3; step++) {
            int before = clashes(l, key);
            if (before == 0 && !(step == 0 && places.size() > 1)) break;
            String[] next = new String[key.length];
            for (int i = 0; i < key.length; i++) {
                String more = part(l.get(i), step);
                next[i] = key[i].isEmpty() ? more : more.isEmpty() ? key[i] : key[i] + " · " + more;
            }
            if (clashes(l, next) < before || step == 0 && places.size() > 1) key = next;
        }
        boolean number = clashes(l, key) > 0;
        Map<String, String> shared = new HashMap<>();
        Map<String, Integer> counts = new HashMap<>();
        for (int i = 0; i < key.length; i++) {
            Channel c = l.get(i);
            String v = key[i];
            if (number) {
                if (i == 0 || !same(l.get(i - 1), c)) counts.clear();
                Integer n = counts.get(v);
                counts.put(v, n = n == null ? 1 : n + 1);
                v = (v.isEmpty() ? "" : v + " · ") + "version " + n;
            }
            if (v.isEmpty() && c.type == Channel.MOVIE) v = "Normale"; // next to "4K": every copy of a film has to be offered
            String known = shared.get(v);
            if (known == null) shared.put(v, known = v);
            c.version = known.isEmpty() ? null : known;
        }
        for (int i = 0, end; i < l.size(); i = end) {
            end = run(l, i);
            if (end - i == 1) continue;
            Map<String, Channel> names = new HashMap<>();
            for (Channel c : l.subList(i, end)) {
                Channel other = names.put(c.name, c);
                if (other != null) c.twin = other.twin = true;
            }
        }
    }

    /** How many lines cannot be told apart from another one of the same episode. */
    private static int clashes(List<Channel> l, String[] key) {
        int n = 0;
        Set<String> seen = new java.util.HashSet<>();
        for (int i = 0; i < key.length; i++) {
            if (i == 0 || !same(l.get(i - 1), l.get(i))) seen.clear();
            if (!seen.add(key[i])) n++;
        }
        return n;
    }

    private static final Set<String> MARKS = new java.util.HashSet<>(Arrays.asList("4K", "UHD", "2160P", "FHD", "1080P", "HD", "720P", "SD", "HEVC", "HDR", "MULTI", "VF", "VFF", "VFQ", "VO", "VOST", "VOSTFR", "FRENCH", "TRUEFRENCH", "SUB"));

    /** 0: country or language, 1: words such as "4K" or "VOSTFR" in the name, 2: category. */
    private static String part(Channel c, int step) {
        if (step == 0) return c.countries.length == 0 ? "Langue non précisée" : Countries.label(c.country());
        if (step == 2) return c.groups.length == 0 ? "Sans catégorie" : c.groups[0];
        StringBuilder b = new StringBuilder();
        for (String w : c.name.split("[^\\p{L}\\p{N}]+")) if (MARKS.contains(w.toUpperCase(java.util.Locale.ROOT))) b.append(b.length() > 0 ? " " : "").append(w);
        return b.toString();
    }

    /** The names of the versions, in the order of the list. Empty when there is only one. */
    public static List<String> versions(Channel show) {
        Set<String> l = new LinkedHashSet<>();
        for (Channel c : show.copies != null ? show.copies : show.episodes) if (c.version != null) l.add(c.version);
        return l.size() < 2 ? new ArrayList<>() : new ArrayList<>(l);
    }

    /** Each episode once, like this one: same version when there is one, else same language. Never another language. */
    public static List<Channel> like(List<Channel> all, Channel c) {
        if (c.version == null) return all;
        List<Channel> out = new ArrayList<>();
        for (int i = 0, end; i < all.size(); i = end) {
            end = run(all, i);
            Channel best = null;
            for (int k = i; k < end; k++) {
                Channel e = all.get(k);
                if (e == c || best != c && c.version.equals(e.version) && (best == null || !c.version.equals(best.version))) best = e;
                else if (best == null && c.country().equals(e.country())) best = e;
            }
            if (best != null) out.add(best);
        }
        return out;
    }

    static String[] join(String[] a, String[] b) {
        if (a.length == 0) return b;
        if (b.length == 0 || Arrays.equals(a, b)) return a;
        Set<String> s = new LinkedHashSet<>(Arrays.asList(a));
        return s.addAll(Arrays.asList(b)) ? s.toArray(new String[0]) : a;
    }
}
