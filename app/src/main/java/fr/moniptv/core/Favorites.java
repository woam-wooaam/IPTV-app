package fr.moniptv.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Favourites are known by their address, and by their name when the provider changes the address. Usable from any thread. */
public final class Favorites {
    private static final class Entry {
        /** list: the playlist it comes from; empty, like name, until it has been seen once. */
        String url, name = "", list = "";
        int type;
    }

    private Map<String, Entry> entries = new LinkedHashMap<>();

    /** json: from json(), or null. old: bare addresses kept by earlier versions, used only without json. */
    public Favorites(String json, Set<String> old) {
        try {
            JSONArray a = json == null ? null : new JSONArray(json);
            if (a != null) for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Entry e = new Entry();
                e.url = o.getString("url");
                e.name = o.optString("name");
                e.list = o.optString("list");
                e.type = o.optInt("type");
                entries.put(e.url, e);
            }
        } catch (JSONException e) { json = null; }
        if (json == null) for (String u : old) {
            Entry e = new Entry();
            e.url = u;
            if (!entries.containsKey(u)) entries.put(u, e);
        }
    }

    public synchronized String json() {
        JSONArray a = new JSONArray();
        try {
            for (Entry e : entries.values()) a.put(new JSONObject().put("url", e.url).put("name", e.name).put("list", e.list).put("type", e.type));
        } catch (JSONException e) { throw new IllegalStateException(e); }
        return a.toString();
    }

    public synchronized Set<String> urls() { return new HashSet<>(entries.keySet()); }

    /** An episode is a favourite when its series is. */
    public synchronized boolean has(Channel c) { return entries.containsKey(c.url) || c.show != null && entries.containsKey(c.show); }

    /** For an episode, the whole series is meant: one entry instead of hundreds. Returns the new state. */
    public synchronized boolean toggle(Channel c, String list) {
        if (has(c)) {
            entries.remove(c.url);
            if (c.show != null) entries.remove(c.show);
            return false;
        }
        Entry e = new Entry();
        e.url = c.show != null ? c.show : c.url;
        e.name = c.show != null ? "" : c.name;
        e.type = c.type;
        e.list = list;
        entries.put(e.url, e);
        return true;
    }

    /** The login is part of many addresses. */
    public synchronized void replace(String before, String after) {
        Map<String, Entry> l = new LinkedHashMap<>();
        for (Entry e : entries.values()) {
            e.url = e.url.replace(before, after);
            l.put(e.url, e);
        }
        entries = l;
    }

    /** Follows contents whose address changed in a new version of their playlist. True when something has to be saved. */
    public synchronized boolean follow(List<Channel> channels, String list) {
        if (entries.isEmpty() || channels.isEmpty()) return false;
        boolean changed = false;
        Set<String> here = new HashSet<>();
        for (Channel c : channels) {
            Entry e = entries.get(c.url);
            if (e == null || !here.add(c.url)) continue;
            if (!e.name.equals(c.name) || !e.list.equals(list) || e.type != c.type) {
                e.name = c.name;
                e.list = list;
                e.type = c.type;
                changed = true;
            }
        }
        Map<String, Entry> lost = new HashMap<>();
        for (Entry e : entries.values()) if (!here.contains(e.url) && e.list.equals(list) && !e.name.isEmpty() && !e.url.startsWith("series:")) lost.put(e.type + e.name, e);
        if (lost.isEmpty()) return changed;
        for (Channel c : channels) {
            Entry e = here.contains(c.url) ? null : lost.remove(c.type + c.name);
            if (e == null) continue;
            e.url = c.url;
            changed = true;
        }
        Map<String, Entry> l = new LinkedHashMap<>();
        for (Entry e : new ArrayList<>(entries.values())) l.put(e.url, e);
        entries = l;
        return changed;
    }
}
