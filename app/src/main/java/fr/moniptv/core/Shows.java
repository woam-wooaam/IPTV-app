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
        for (Channel s : shows.values()) Collections.sort(s.episodes, (a, b) -> a.season != b.season ? a.season - b.season : a.episode - b.episode);
        return new ArrayList<>(shows.values());
    }

    private static String key(Titles t) { return Titles.key(t.title) + (t.year > 0 ? "-" + t.year : ""); }

    /** Same text for the same film or episode, whatever its language tag or quality. Null for a live channel or a whole series. */
    public static String id(Channel c) {
        if (c.type == Channel.LIVE || c.episodes != null) return null;
        if (c.recordId == null) {
            // Without a number, only the exact name tells two episodes apart.
            c.recordId = c.type == Channel.MOVIE ? id(c.name) : c.show != null && c.episode > 0 ? c.show + "|" + c.season + "|" + c.episode : c.show == null ? id(c.name) : exact(c.name);
        }
        return c.recordId;
    }

    /** Every id under which a recording with this title may be looked for. */
    public static String[] ids(String title) { return new String[] {id(title), exact(title)}; }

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

    private static String[] join(String[] a, String[] b) {
        if (a.length == 0) return b;
        if (b.length == 0 || Arrays.equals(a, b)) return a;
        Set<String> s = new LinkedHashSet<>(Arrays.asList(a));
        return s.addAll(Arrays.asList(b)) ? s.toArray(new String[0]) : a;
    }
}
