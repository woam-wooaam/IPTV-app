package fr.moniptv.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Playlists list every episode separately; this gathers them into one entry per series. */
public final class Shows {
    private Shows() {}

    public static List<Channel> group(List<Channel> all) {
        Map<String, Channel> shows = new LinkedHashMap<>();
        for (Channel c : all) {
            if (c.type != Channel.SERIES) continue;
            Titles t = Titles.parse(c.name);
            c.season = t.season;
            c.episode = t.episode;
            String key = Titles.key(t.title) + (t.year > 0 ? "-" + t.year : "");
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
            if (s.logo.isEmpty()) s.logo = c.logo;
            if (s.countries != c.countries) s.countries = join(s.countries, c.countries);
            if (s.groups != c.groups) s.groups = join(s.groups, c.groups);
            s.episodes.add(c);
        }
        for (Channel s : shows.values()) Collections.sort(s.episodes, (a, b) -> a.season != b.season ? a.season - b.season : a.episode - b.episode);
        return new ArrayList<>(shows.values());
    }

    private static String[] join(String[] a, String[] b) {
        if (a.length == 0) return b;
        if (b.length == 0 || Arrays.equals(a, b)) return a;
        Set<String> s = new LinkedHashSet<>(Arrays.asList(a));
        return s.addAll(Arrays.asList(b)) ? s.toArray(new String[0]) : a;
    }
}
