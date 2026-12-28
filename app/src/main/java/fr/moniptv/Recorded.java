package fr.moniptv;

import fr.moniptv.core.Channel;
import fr.moniptv.core.Shows;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Tells which films and episodes of the playlist are already on this device. Compared by title, so older recordings count too. */
final class Recorded {
    private static volatile Map<String, Recording> index = Collections.emptyMap();
    /** Address of a series to its number of whole episodes. */
    private static volatile Map<String, Integer> shows = Collections.emptyMap();
    private static String last = "";

    private Recorded() {}

    /** Null when nothing of it is here. */
    static Recording of(Channel c) {
        if (index.isEmpty()) return null;
        String id = Shows.id(c);
        return id == null ? null : index.get(id);
    }

    static int episodes(Channel show) {
        Integer n = shows.get(show.url);
        return n == null ? 0 : n;
    }

    static boolean whole(Recording r) { return r.state.equals(Recording.DONE) && r.error.isEmpty() && (r.percent < 0 || r.percent >= 99); }

    static String label(Recording r) {
        String p = r.percent >= 0 ? " · " + r.percent + " %" : "";
        return whole(r) ? "Enregistré" : r.paused() ? "Enregistrement en pause" + p : "Enregistré en partie" + p;
    }

    /** Reads the folders again and tells the screens when something changed. */
    static void refresh() { App.IO.execute(Recorded::read); }

    private static synchronized void read() {
        Map<String, Recording> found = new HashMap<>();
        Map<String, Integer> count = new HashMap<>();
        StringBuilder all = new StringBuilder();
        List<Recording> l = Recording.all(App.me);
        for (Recording r : l) {
            if (r.type == Channel.LIVE || r.bytes <= 0 || r.state.equals(Recording.RUNNING) || r.state.equals(Recording.FAILED)) continue;
            all.append(r.dir.getPath()).append(r.state).append(r.percent).append('\n');
            for (String id : Shows.ids(r.title)) {
                Recording old = found.get(id);
                if (old == null || !whole(old) && (whole(r) || r.percent > old.percent)) found.put(id, r);
            }
        }
        for (Map.Entry<String, Recording> e : found.entrySet()) {
            if (!e.getKey().startsWith("series:") || !whole(e.getValue())) continue;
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
