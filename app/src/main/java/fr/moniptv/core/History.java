package fr.moniptv.core;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Where films, episodes and recordings were left, most recent first. A series keeps only its current episode. */
public final class History {
    private static final int MAX = 100;
    /** Below this nothing is kept: the person was only having a look. */
    private static final long START = 30_000;

    public static final class Entry {
        public String url = "", name = "", logo = "", show = "", userAgent = "", referrer = "";
        public int type;
        /** Milliseconds. duration 0: next episode, not started yet. */
        public long position, duration;

        public int percent() { return duration > 0 ? (int) Math.max(1, Math.min(100, position * 100 / duration)) : 0; }

        /** Enough to play it again when the playlist no longer lists it. */
        public Channel channel() {
            Channel c = new Channel();
            c.url = url;
            c.name = name;
            c.logo = logo;
            c.type = type;
            c.show = show.isEmpty() ? null : show;
            c.userAgent = userAgent.isEmpty() ? null : userAgent;
            c.referrer = referrer.isEmpty() ? null : referrer;
            return c;
        }
    }

    private final File file;
    private final List<Entry> entries = new ArrayList<>();
    private int version;

    public History(File f) {
        file = f;
        try (InputStream in = new FileInputStream(f)) {
            JSONArray a = new JSONArray(new String(Http.readAll(in, 5_000_000), StandardCharsets.UTF_8));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Entry e = new Entry();
                e.url = o.getString("url");
                e.name = o.optString("name");
                e.logo = o.optString("logo");
                e.show = o.optString("show");
                e.userAgent = o.optString("agent");
                e.referrer = o.optString("referrer");
                e.type = o.optInt("type");
                e.position = o.optLong("position");
                e.duration = o.optLong("duration");
                entries.add(e);
            }
        } catch (IOException | JSONException e) {
            // First start, or a damaged file: begin with an empty list.
        }
    }

    public synchronized int version() { return version; }
    public synchronized List<Entry> list() { return new ArrayList<>(entries); }

    public synchronized Entry get(String url) {
        for (Entry e : entries) if (e.url.equals(url)) return e;
        return null;
    }

    public synchronized Entry ofShow(String show) {
        for (Entry e : entries) if (!e.show.isEmpty() && e.show.equals(show)) return e;
        return null;
    }

    /** True when so little is left that only the credits remain. */
    public static boolean finished(long position, long duration) {
        return duration > 0 && duration - position <= Math.min(300_000, Math.max(20_000, duration / 20));
    }

    /** next: the following episode, or null. */
    public synchronized void update(Channel c, long position, long duration, Channel next) {
        if (duration <= 0) return;
        Entry old = get(c.url);
        if (finished(position, duration)) {
            remove(c);
            if (next != null) put(entry(next, 0, 0));
            return;
        }
        if (position < START) {
            // Started again from the beginning: forget the old place, but do not list it for a glance.
            if (old != null && old.duration > 0 && position > 5_000) put(entry(c, position, duration));
            return;
        }
        put(entry(c, position, duration));
    }

    private static Entry entry(Channel c, long position, long duration) {
        Entry e = new Entry();
        e.url = c.url;
        e.name = c.name;
        e.logo = !c.logo.isEmpty() ? c.logo : c.spareLogo;
        e.show = c.show == null ? "" : c.show;
        e.userAgent = c.userAgent == null ? "" : c.userAgent;
        e.referrer = c.referrer == null ? "" : c.referrer;
        e.type = c.type;
        e.position = position;
        e.duration = duration;
        return e;
    }

    private void put(Entry e) {
        for (int i = entries.size() - 1; i >= 0; i--) {
            Entry o = entries.get(i);
            if (o.url.equals(e.url) || !e.show.isEmpty() && o.show.equals(e.show)) entries.remove(i);
        }
        entries.add(0, e);
        while (entries.size() > MAX) entries.remove(entries.size() - 1);
        version++;
    }

    /** Removes the content, or the place kept in its series. */
    public synchronized void remove(Channel c) {
        for (int i = entries.size() - 1; i >= 0; i--) {
            Entry o = entries.get(i);
            if (o.url.equals(c.url) || c.show != null && o.show.equals(c.show)) {
                entries.remove(i);
                version++;
            }
        }
    }

    /** The provider's login is part of the addresses. */
    public synchronized void replace(String before, String after) {
        for (Entry e : entries) e.url = e.url.replace(before, after);
        version++;
    }

    /** Writes to a temporary file first, so that a power cut cannot damage the list. */
    public synchronized void save() {
        JSONArray a = new JSONArray();
        File tmp = new File(file.getPath() + ".tmp");
        try {
            for (Entry e : entries) a.put(new JSONObject().put("url", e.url).put("name", e.name).put("logo", e.logo).put("show", e.show).put("agent", e.userAgent)
                    .put("referrer", e.referrer).put("type", e.type).put("position", e.position).put("duration", e.duration));
            try (OutputStream o = new FileOutputStream(tmp)) { o.write(a.toString().getBytes(StandardCharsets.UTF_8)); }
            tmp.renameTo(file);
        } catch (IOException | JSONException e) { tmp.delete(); }
    }
}
