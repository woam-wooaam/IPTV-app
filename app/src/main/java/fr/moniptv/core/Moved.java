package fr.moniptv.core;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Finds contents again when the provider changes their addresses: by kind, name and language, in the playlist they come from. */
final class Moved {
    /** Something kept outside the playlist that points to one of its lines. */
    static class Item {
        /** list: playlist it comes from; country: Channel.country(). Both empty until known. */
        public String url = "", name = "", list = "", country = "";
        public int type;

        final void from(Channel c, String from) {
            name = c.name;
            country = c.country();
            type = c.type;
            list = from;
        }
    }

    private Moved() {}

    /** only: there is no other playlist, so that items without a known one are from here. True when an item changed. */
    static boolean follow(Collection<? extends Item> items, List<Channel> channels, String list, boolean only) {
        Map<String, List<Item>> byUrl = new HashMap<>();
        for (Item i : items) {
            if (i.url.startsWith("file:") || i.url.startsWith("series:") || i.url.startsWith("films:")) continue;
            List<Item> l = byUrl.get(i.url);
            if (l == null) byUrl.put(i.url, l = new ArrayList<>());
            l.add(i);
        }
        if (byUrl.isEmpty() || channels.isEmpty()) return false;
        boolean changed = false;
        Set<String> here = new HashSet<>();
        for (Channel c : channels) {
            List<Item> l = byUrl.get(c.url);
            if (l == null || !here.add(c.url)) continue;
            for (Item i : l) {
                if (i.name.equals(c.name) && i.list.equals(list) && i.country.equals(c.country()) && i.type == c.type) continue;
                i.from(c, list);
                changed = true;
            }
        }
        Map<String, List<Item>> exact = new HashMap<>(), loose = new HashMap<>();
        Set<String> names = new HashSet<>();
        for (Map.Entry<String, List<Item>> e : byUrl.entrySet()) {
            if (here.contains(e.getKey())) continue;
            for (Item i : e.getValue()) {
                if (i.name.isEmpty() || !i.list.equals(list) && !(only && i.list.isEmpty())) continue;
                names.add(i.name);
                put(exact, i.type + "\n" + i.country + "\n" + i.name, i);
                if (i.country.isEmpty()) put(loose, i.type + "\n" + i.name, i);
            }
        }
        if (names.isEmpty()) return changed;
        Map<String, Channel> maybe = new HashMap<>();
        Set<String> several = new HashSet<>();
        for (Channel c : channels) {
            if (!names.contains(c.name) || here.contains(c.url)) continue;
            List<Item> l = exact.remove(c.type + "\n" + c.country() + "\n" + c.name);
            if (l != null) for (Item i : l) {
                i.url = c.url;
                i.from(c, list);
                changed = true;
            }
            String k = c.type + "\n" + c.name;
            Channel first = maybe.get(k);
            if (first == null) maybe.put(k, c); else if (!first.url.equals(c.url)) several.add(k);
        }
        // Language unknown: only when no other line has this name.
        for (Map.Entry<String, List<Item>> e : loose.entrySet()) {
            Channel c = several.contains(e.getKey()) ? null : maybe.get(e.getKey());
            if (c != null) for (Item i : e.getValue()) if (!i.url.equals(c.url)) {
                i.url = c.url;
                i.from(c, list);
                changed = true;
            }
        }
        return changed;
    }

    private static void put(Map<String, List<Item>> m, String k, Item i) {
        List<Item> l = m.get(k);
        if (l == null) m.put(k, l = new ArrayList<>());
        l.add(i);
    }
}
