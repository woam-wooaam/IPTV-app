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

    public static final class Entry extends Moved.Item {
        public String logo = "", show = "", userAgent = "", referrer = "";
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
    /** Playlist on screen: what is watched comes from it. */
    private volatile String list = "";
    private final List<Entry> entries = new ArrayList<>();
    private int version;
    /** Films and series watched for a while, last one first: Channel.film or Channel.show. */
    private final List<String> seen = new ArrayList<>();
    private static final long WATCHED = 300_000;

    public History(File f) {
        file = f;
        try (InputStream in = new FileInputStream(f)) {
            JSONArray a = new JSONArray(new String(Http.readAll(in, 5_000_000), StandardCharsets.UTF_8));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                if (o.has("seen")) { // the last one, so that earlier versions of the app read the others
                    JSONArray s = o.getJSONArray("seen");
                    for (int k = 0; k < s.length(); k++) seen.add(s.getString(k));
                    continue;
                }
                Entry e = new Entry();
                e.url = o.getString("url");
                e.name = o.optString("name");
                e.logo = o.optString("logo");
                e.show = o.optString("show");
                e.userAgent = o.optString("agent");
                e.referrer = o.optString("referrer");
                e.type = o.optInt("type");
                e.list = o.optString("list");
                e.country = o.optString("country");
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

    public synchronized List<String> seen() { return new ArrayList<>(seen); }

    /** Same as get(), for an entry that may stand for several copies of a film. */
    public synchronized Entry of(Channel c) {
        if (c.copies == null) return get(c.url);
        for (Entry e : entries) for (Channel o : c.copies) if (e.url.equals(o.url)) return e;
        return null;
    }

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
        String work = c.show != null ? c.show : c.film;
        if (work != null && (position >= WATCHED || finished(position, duration)) && (seen.isEmpty() || !seen.get(0).equals(work))) {
            seen.remove(work);
            seen.add(0, work);
            if (seen.size() > 20) seen.remove(20);
            version++;
        }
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

    private Entry entry(Channel c, long position, long duration) {
        Entry e = new Entry();
        e.url = c.url;
        e.from(c, c.url.startsWith("file:") ? "" : list);
        e.logo = !c.logo.isEmpty() ? c.logo : c.spareLogo;
        e.show = c.show == null ? "" : c.show;
        e.userAgent = c.userAgent == null ? "" : c.userAgent;
        e.referrer = c.referrer == null ? "" : c.referrer;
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

    public void playlist(String id) { list = id; }

    /** After a new version of the playlist was read: see Moved. True when something has to be saved. */
    public synchronized boolean follow(List<Channel> channels, String from, boolean only) {
        if (!Moved.follow(entries, channels, from, only)) return false;
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (int i = 0; i < entries.size();) if (seen.add(entries.get(i).url)) i++; else entries.remove(i); // the most recent one stays
        version++;
        return true;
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
                    .put("referrer", e.referrer).put("type", e.type).put("list", e.list).put("country", e.country).put("position", e.position).put("duration", e.duration));
            if (!seen.isEmpty()) a.put(new JSONObject().put("seen", new JSONArray(seen)));
            try (OutputStream o = new FileOutputStream(tmp)) { o.write(a.toString().getBytes(StandardCharsets.UTF_8)); }
            tmp.renameTo(file);
        } catch (IOException | JSONException e) { tmp.delete(); }
    }
}
