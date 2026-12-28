package fr.moniptv;

import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import fr.moniptv.core.Catalog;
import fr.moniptv.core.Channel;
import fr.moniptv.core.Details;
import fr.moniptv.core.French;
import fr.moniptv.core.Http;
import fr.moniptv.core.Shows;
import fr.moniptv.core.Titles;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Classifies films and series by year, kind and language, in the background: names and categories first,
 * then what the provider knows about all of them at once, then TMDB for the rest, one title at a time.
 */
final class Sorter {
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor(r -> new Thread(() -> {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
        r.run();
    }, "sorter"));
    private static final int DAYS = 60;
    private static final long WEEK = 7L * 24 * 3600 * 1000;

    /** A newer list makes the work on the older one stop. */
    private static volatile int run;
    private static volatile String status = "";
    private static Catalog catalog;

    private Sorter() {}

    /** Reads the disk the first time. */
    static synchronized Catalog catalog() {
        if (catalog == null) catalog = new Catalog(new File(App.me.getFilesDir(), "catalog.txt"));
        return catalog;
    }

    private static SharedPreferences prefs() { return App.me.library.prefs(); }
    static boolean paused() { return prefs().getBoolean("sortPaused", false); }
    static void pause(boolean on) { prefs().edit().putBoolean("sortPaused", on).apply(); }
    static String status() { return status; }

    static void start(List<Channel> channels, List<Channel> shows, String id, File list, boolean again) {
        int me = ++run;
        WORK.execute(() -> {
            try { work(me, channels, shows, id, list, again); } catch (RuntimeException | OutOfMemoryError e) { status = "Classement interrompu : " + Library.explain(e); }
        });
    }

    private static void work(int me, List<Channel> channels, List<Channel> shows, String id, File list, boolean again) {
        if (me != run) return;
        status = "Lecture des titres…";
        List<Channel> items = new ArrayList<>();
        for (Channel c : channels) if (c.type == Channel.MOVIE) items.add(c);
        int films = items.size();
        items.addAll(shows);
        Catalog.Name[] names = names(me, items, films, id, list);
        if (names == null) return;
        applyAll(me, items, names);

        String key = DetailActivity.key();
        if (!usable()) { status = "Pas de Wi-Fi : le classement continuera plus tard."; return; }
        long last = prefs().getLong("provided:" + id, 0);
        if ((again || System.currentTimeMillis() - last > WEEK) && !items.isEmpty()) {
            status = "Lecture des informations du fournisseur…";
            if (provider(me, items, films, shows)) prefs().edit().putLong("provided:" + id, System.currentTimeMillis()).apply();
            catalog().save();
            if (me != run) return;
            applyAll(me, items, names);
        }
        if (key.isEmpty()) { status = ""; return; }
        ask(me, items, names, key);
    }

    /** Null when a newer list has arrived. Reading a title is slow: the result is kept until the list changes. */
    private static Catalog.Name[] names(int me, List<Channel> items, int films, String id, File list) {
        File saved = new File(App.me.getFilesDir(), "names_" + id + ".txt");
        String stamp = "1 " + films + " " + list.lastModified() + " " + list.length();
        Catalog.Name[] n = new Catalog.Name[items.size()];
        for (int i = films; i < n.length; i++) {
            Titles t = Titles.parse(items.get(i).name);
            n[i] = new Catalog.Name(t.title, t.year);
        }
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(saved), StandardCharsets.UTF_8))) {
            if (stamp.equals(r.readLine())) {
                int i = 0;
                for (String l; i < films && (l = r.readLine()) != null; i++) {
                    String[] p = l.split("\t", 3);
                    n[i] = new Catalog.Name(p[2], Integer.parseInt(p[1]));
                    Shows.id(items.get(i), p[0]);
                }
                if (i == films) return n;
            }
        } catch (IOException | RuntimeException e) { /* first time, or damaged */ }
        for (int i = 0; i < films; i++) {
            if (me != run) return null;
            Titles t = Titles.parse(items.get(i).name);
            n[i] = new Catalog.Name(t.title, t.year);
            Shows.id(items.get(i));
            if (i % 500 == 0) status = "Lecture des titres : " + i + " sur " + films;
        }
        File tmp = new File(saved.getPath() + ".tmp");
        try (Writer w = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(tmp), StandardCharsets.UTF_8))) {
            w.write(stamp + "\n");
            for (int i = 0; i < films; i++) w.write(clean(Shows.id(items.get(i))) + "\t" + n[i].year + "\t" + clean(n[i].title) + "\n");
        } catch (IOException e) { tmp.delete(); return n; }
        if (!tmp.renameTo(saved)) tmp.delete();
        return n;
    }

    private static String clean(String s) { return s.replaceAll("[\\t\\r\\n]", " "); }

    private static void applyAll(int me, List<Channel> items, Catalog.Name[] names) {
        Catalog k = catalog();
        for (int i = 0; i < names.length; i++) k.apply(items.get(i), names[i]);
        French.spread(items);
        tell(me);
    }

    private static void tell(int me) { App.UI.post(() -> { if (me == run) App.me.library.classified(); }); }

    /** Not on mobile data: the lists of a provider can weigh tens of megabytes. */
    private static boolean usable() {
        ConnectivityManager m = (ConnectivityManager) App.me.getSystemService(android.content.Context.CONNECTIVITY_SERVICE);
        NetworkInfo n = m.getActiveNetworkInfo();
        return n != null && n.isConnected() && !m.isActiveNetworkMetered();
    }

    /** True when the provider answered. Many only sell the list, and answer nothing. */
    private static boolean provider(int me, List<Channel> items, int films, List<Channel> shows) {
        Catalog k = catalog();
        boolean answered = false;
        String api = null;
        Map<String, Channel> byNumber = new HashMap<>();
        for (Channel c : items.subList(0, films)) {
            String a = Details.api(c.url);
            if (a == null || api != null && !a.equals(api)) continue;
            api = a;
            String n = c.url.substring(c.url.lastIndexOf('/') + 1);
            byNumber.put(n.indexOf('.') < 0 ? n : n.substring(0, n.indexOf('.')), c);
        }
        if (api != null) try {
            Details.provider(api, false, (n, i, name) -> k.put(byNumber.containsKey(n) ? Catalog.key(byNumber.get(n)) : null, i));
            answered = true;
        } catch (IOException | RuntimeException e) { /* the names will do */ }
        if (me != run) return false;
        if (!shows.isEmpty()) api = Details.api(shows.get(0).episodes.get(0).url);
        if (api != null && !shows.isEmpty()) {
            Map<String, Channel> byName = new HashMap<>();
            for (Channel s : shows) byName.put(s.url, s);
            try {
                Details.provider(api, true, (n, i, name) -> {
                    Titles t = Titles.parse(name);
                    String key = "series:" + Titles.key(t.title);
                    int year = t.year > 0 ? t.year : i.year;
                    if (byName.containsKey(key + "-" + year)) k.put(key + "-" + year, i); else if (byName.containsKey(key)) k.put(key, i);
                });
                answered = true;
            } catch (IOException | RuntimeException e) { /* the names will do */ }
        }
        return answered;
    }

    /** What is still unknown, one title at a time. Several lines of the same film are one question. */
    private static void ask(int me, List<Channel> items, Catalog.Name[] names, String key) {
        Catalog k = catalog();
        int today = (int) (System.currentTimeMillis() / (24L * 3600 * 1000));
        Map<String, List<Integer>> todo = new LinkedHashMap<>();
        for (int i = 0; i < names.length; i++) {
            Channel c = items.get(i);
            String id = Catalog.key(c);
            if (id == null || c.year > 0 && c.genres != 0 && c.french != French.UNKNOWN) continue;
            Catalog.Info info = k.get(id);
            if (info != null && info.asked > 0 && today - info.asked < DAYS) continue;
            List<Integer> l = todo.get(id);
            if (l == null) todo.put(id, l = new ArrayList<>());
            l.add(i);
        }
        int done = 0, failures = 0, total = todo.size();
        long told = System.currentTimeMillis();
        for (Map.Entry<String, List<Integer>> e : todo.entrySet()) {
            while (me == run && (paused() || PlayerActivity.playing != null || CompressService.running())) {
                status = (paused() ? "En pause : " : "Attend la fin de la vidéo : ") + done + " sur " + total;
                sleep(2000);
            }
            if (me != run) return;
            status = "Recherche sur TMDB : " + done + " sur " + total;
            int first = e.getValue().get(0);
            long began = System.currentTimeMillis();
            try {
                k.put(e.getKey(), Details.quick(names[first].title, names[first].year, items.get(first).episodes != null, key));
                for (int i : e.getValue()) k.apply(items.get(i), names[i]);
                done++;
                failures = 0;
            } catch (Details.BadKey x) {
                status = "Clé TMDB refusée";
                break;
            } catch (IOException x) {
                boolean busy = x instanceof Http.StatusException && ((Http.StatusException) x).code == 429;
                if (++failures > 8 || !usable()) { status = "TMDB injoignable : la suite au prochain lancement."; break; }
                sleep(busy ? 10_000 : failures * 1000L);
            }
            // The screen is not redrawn for each title, and TMDB is not rushed.
            if (System.currentTimeMillis() - told > 30_000) {
                told = System.currentTimeMillis();
                k.save();
                tell(me);
            }
            sleep(Math.max(0, 100 - (System.currentTimeMillis() - began)));
        }
        if (done == total) status = "";
        French.spread(items);
        k.save();
        if (done > 0) tell(me);
    }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    // ---- What the video or the person says ----

    /** Languages of the sound tracks, null or "und" when the video does not say. */
    static void heard(Channel c, List<String> languages) {
        if (c.type == Channel.LIVE || languages.isEmpty()) return;
        boolean french = false, silent = false;
        for (String l : languages) {
            french |= l != null && l.startsWith("fr");
            silent |= l == null || l.isEmpty() || l.equals("und");
        }
        if (french || !silent) say(c, french ? Catalog.HEARD_YES : Catalog.HEARD_NO);
    }

    /** what: one of Catalog's values. c: a film, an episode or a whole series. */
    static void say(Channel c, int what) {
        App.IO.execute(() -> {
            Catalog k = catalog();
            String place = Catalog.place(c);
            k.heard(place, what);
            if (c.episodes != null) for (String v : Shows.versions(c)) k.heard(c.url + "|" + v, what);
            k.save();
            App.UI.post(() -> {
                List<Channel> l = new ArrayList<>(Arrays.asList(c));
                for (Channel s : App.me.library.shows) if (c.show != null && s.url.equals(c.show)) l.add(s);
                boolean changed = false;
                for (Channel x : l) {
                    byte before = x.french;
                    Titles t = Titles.parse(x.name);
                    k.apply(x, new Catalog.Name(t.title, t.year));
                    changed |= x.french != before;
                }
                if (changed) App.me.library.classified();
            });
        });
    }
}
