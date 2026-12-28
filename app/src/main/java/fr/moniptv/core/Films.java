package fr.moniptv.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Playlists list a film once per language, quality or category; this gathers those lines into one entry with several copies. */
public final class Films {
    private Films() {}

    /** names: title and year of each film, in the same order. A film that comes once stays as it is. */
    public static List<Channel> group(List<Channel> films, Catalog.Name[] names) {
        Map<String, List<Integer>> byTitle = new LinkedHashMap<>();
        for (int i = 0; i < films.size(); i++) {
            String k = Titles.key(names[i].title);
            if (k.isEmpty()) k = "=" + films.get(i).url;
            List<Integer> l = byTitle.get(k);
            if (l == null) byTitle.put(k, l = new ArrayList<>(1));
            l.add(i);
        }
        Channel[] at = new Channel[films.size()]; // each entry stands where its first line was
        for (Map.Entry<String, List<Integer>> e : byTitle.entrySet()) for (List<Integer> same : split(e.getValue(), names)) {
            int year = 0;
            for (int i : same) if (year == 0) year = names[i].year;
            String key = "films:" + e.getKey() + (year > 0 ? "-" + year : "");
            List<Channel> copies = new ArrayList<>(same.size());
            for (int i : same) {
                Channel c = films.get(i);
                c.film = key;
                c.version = null;
                c.twin = false;
                copies.add(c);
            }
            if (copies.size() > 1) Shows.versions(copies); // also drops the lines with the same address
            at[same.get(0)] = copies.size() == 1 ? copies.get(0) : entry(key, names[same.get(0)].title + (year > 0 ? " (" + year + ")" : ""), copies);
        }
        List<Channel> out = new ArrayList<>(byTitle.size());
        for (Channel c : at) if (c != null) out.add(c);
        return out;
    }

    /** Two films may share a title: the year tells them apart. Release dates differ by one from a country to another. */
    private static List<List<Integer>> split(List<Integer> l, Catalog.Name[] names) {
        if (l.size() == 1) return Collections.singletonList(l);
        List<Integer> dated = new ArrayList<>(), others = new ArrayList<>();
        for (int i : l) (names[i].year > 0 ? dated : others).add(i);
        Collections.sort(dated, (a, b) -> names[a].year - names[b].year);
        List<List<Integer>> out = new ArrayList<>();
        int start = 0;
        for (int i : dated) {
            if (out.isEmpty() || names[i].year > start + 1) { out.add(new ArrayList<>()); start = names[i].year; }
            out.get(out.size() - 1).add(i);
        }
        if (!others.isEmpty()) { if (out.size() == 1) out.get(0).addAll(others); else out.add(others); }
        for (List<Integer> o : out) Collections.sort(o);
        return out;
    }

    private static Channel entry(String key, String name, List<Channel> copies) {
        Channel f = new Channel();
        f.type = Channel.MOVIE;
        f.url = f.film = key;
        f.name = name;
        f.copies = copies;
        f.auth = copies.get(0).auth;
        for (Channel c : copies) {
            if (f.logo.isEmpty()) f.logo = c.logo;
            if (f.spareLogo.isEmpty()) f.spareLogo = c.spareLogo;
            f.countries = Shows.join(f.countries, c.countries);
            f.groups = Shows.join(f.groups, c.groups);
        }
        sum(f);
        return f;
    }

    /** What the copies are known to be, together: in French as soon as one is. */
    public static void sum(Channel f) {
        if (f.copies == null) return;
        f.year = 0;
        f.genres = 0;
        f.french = 0;
        f.fame = 0;
        f.work = 0;
        f.made = false;
        for (Channel c : f.copies) {
            if (f.year == 0) f.year = c.year;
            if (f.genres == 0) f.genres = c.genres;
            f.french = (byte) Math.max(f.french, c.french);
            if (f.work == 0) { f.work = c.work; f.fame = c.fame; }
            f.made |= c.made;
        }
    }

    /** The lines behind an entry: its copies, or itself. */
    public static List<Channel> copies(Channel c) { return c.copies == null ? Collections.singletonList(c) : c.copies; }

    /** The copy to play: the one chosen before, else French first, then a picture that is not needlessly heavy. */
    public static Channel best(Channel f, String version) {
        Channel best = null;
        int top = -1;
        for (Channel c : copies(f)) {
            if (version != null && version.equals(c.version)) return c;
            String v = " " + (c.version == null ? "" : c.version.toUpperCase(java.util.Locale.ROOT)) + " " + c.name.toUpperCase(java.util.Locale.ROOT) + " ";
            int s = c.french * 10 + (v.matches("(?s).*[^A-Z0-9](4K|UHD|2160P)[^A-Z0-9].*") ? 0 : v.matches("(?s).*[^A-Z0-9](SD|CAM|TS|480P)[^A-Z0-9].*") ? 1 : 5);
            if (s > top) { top = s; best = c; }
        }
        return best;
    }
}
