package fr.moniptv;

import fr.moniptv.core.Channel;
import fr.moniptv.core.Owned;
import fr.moniptv.core.Shows;
import fr.moniptv.core.Unfinished;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Tells which films and episodes of the playlist are already on this device, version by version. */
final class Recorded {
    /** Film or episode, whatever its version, to its recordings. */
    private static volatile Map<String, List<Recording>> index = Collections.emptyMap();
    /** Address of a series to its number of whole episodes. */
    private static volatile Map<String, Integer> shows = Collections.emptyMap();
    private static String last = "";

    private Recorded() {}

    /** Recognises a line of the playlist without revealing its address, which often holds a login: recordings may be on a USB drive. */
    static synchronized String source(String url) {
        android.content.SharedPreferences p = App.me.library.prefs();
        String salt = p.getString("salt", "");
        if (salt.isEmpty()) p.edit().putString("salt", salt = UUID.randomUUID().toString()).apply();
        try {
            byte[] h = MessageDigest.getInstance("SHA-256").digest((salt + url.substring(url.lastIndexOf('/') + 1)).getBytes(StandardCharsets.UTF_8));
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < 10; i++) b.append(Character.forDigit(h[i] >> 4 & 15, 16)).append(Character.forDigit(h[i] & 15, 16));
            return b.toString();
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    private static int match(Channel c, String line, Recording r) { return Owned.match(c, line, r.title, r.source, r.country, r.version); }

    /** Null when nothing of it is here. The best one when there are several. */
    static Recording of(Channel c) {
        if (index.isEmpty()) return null;
        if (c.copies != null) {
            Recording found = null;
            for (Channel o : c.copies) {
                Recording r = of(o);
                if (r != null && whole(r)) return r;
                if (found == null) found = r;
            }
            return found;
        }
        String id = Shows.id(c);
        List<Recording> l = id == null ? null : index.get(id);
        if (l == null) return null;
        String line = source(c.url);
        Recording best = null;
        int score = 0;
        for (Recording r : l) {
            int m = match(c, line, r);
            if (m == Owned.NO) continue;
            int s = (r.source.equals(line) ? 4000 : 0) + (whole(r) ? 2000 : 0) + m * 500 + Math.max(0, r.percent);
            if (s > score) { score = s; best = r; }
        }
        return best;
    }

    static int episodes(Channel show) {
        Integer n = shows.get(show.url);
        return n == null ? 0 : n;
    }

    static boolean whole(Recording r) { return r.state.equals(Recording.DONE) && r.error.isEmpty() && (r.percent < 0 || r.percent >= 99); }

    static String label(Channel c, Recording r) {
        String p = r.percent >= 0 ? " · " + r.percent + " %" : "";
        return (whole(r) ? "Enregistré" : r.queued() ? "En attente" + p : r.paused() ? "Enregistrement en pause" + p : "Enregistré en partie" + p) + (unsure(c, r) ? " (version inconnue)" : "");
    }

    private static boolean unsure(Channel c, Recording r) { return c.copies == null && match(c, source(c.url), r) == Owned.MAYBE; }

    /** Reads the folders again and tells the screens when something changed. */
    static void refresh() { App.IO.execute(Recorded::read); }

    private static synchronized void read() {
        Map<String, List<Recording>> found = new HashMap<>();
        Map<String, Integer> count = new HashMap<>();
        StringBuilder all = new StringBuilder();
        for (Recording r : Recording.all(App.me)) {
            if (r.type == Channel.LIVE || r.bytes <= 0 || r.state.equals(Recording.RUNNING) || r.state.equals(Recording.FAILED)) continue;
            if (r.source.isEmpty() && r.paused()) { // from an earlier version: its address is still known
                Unfinished u = Unfinished.read(RecordService.note(r.dir.getName()));
                if (u != null) r.source = source(u.url);
            }
            all.append(r.dir.getPath()).append(r.state).append(r.percent).append('\n');
            for (String id : Shows.ids(r.title)) {
                List<Recording> l = found.get(id);
                if (l == null) found.put(id, l = new ArrayList<>());
                if (!l.contains(r)) l.add(r);
            }
        }
        for (Map.Entry<String, List<Recording>> e : found.entrySet()) {
            if (!e.getKey().startsWith("series:")) continue;
            boolean one = false;
            for (Recording r : e.getValue()) one |= whole(r);
            if (!one) continue;
            String show = e.getKey().substring(0, e.getKey().indexOf('|'));
            Integer n = count.get(show);
            count.put(show, n == null ? 1 : n + 1);
        }
        index = found;
        shows = count;
        if (all.toString().equals(last)) return;
        last = all.toString();
        App.UI.post(RecordService::tell);
    }
}
