package fr.moniptv;

import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import fr.moniptv.core.Catalog;
import fr.moniptv.core.Channel;
import fr.moniptv.core.Details;
import fr.moniptv.core.Facts;
import fr.moniptv.core.Films;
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
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Classifies films and series by year, kind and language, in the background: names and categories first,
 * then what the provider knows about all of them at once, then the file of Facts, made from Wikidata, for the rest.
 * Nobody is told what the playlist holds: that file is downloaded whole and searched here.
 */
final class Sorter {
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor(r -> new Thread(() -> {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
        r.run();
    }, "sorter"));
    /** Replaced in tests. */
    static String facts = "https://github.com/" + Updater.REPOSITORY + "/releases/download/catalogue/catalogue.txt.gz";
    private static final long MONTH = 30L * 24 * 3600 * 1000, LARGEST = 60_000_000;
    private static final long WEEK = 7L * 24 * 3600 * 1000;

    /** A newer list makes the work on the older one stop. */
    private static volatile int run;
    private static volatile String status = "";
    private static Catalog catalog;
    /** The films of the list, gathered: made once per list. Only used on the thread below. */
    private static List<Channel> gathered, from;
    /** The file of Facts has a new column when this grows: it is then fetched before its time. */
    private static final int FORMAT = 2;

    private Sorter() {}

    /** Reads the disk the first time. */
    static synchronized Catalog catalog() {
        if (catalog == null) catalog = new Catalog(new File(App.me.getFilesDir(), "catalog.txt"));
        return catalog;
    }

    private static SharedPreferences prefs() { return App.me.library.prefs(); }
    static String status() { return status; }

    static void start(List<Channel> channels, List<Channel> shows, String id, File list, boolean again) {
        int me = ++run;
        WORK.execute(() -> {
            try { work(me, channels, shows, id, list, again); } catch (RuntimeException | OutOfMemoryError e) {
                status = "Classement interrompu : " + Library.explain(e);
                App.UI.post(() -> { if (me == run && !App.me.library.filed) App.me.library.filed(channels, null); });
            }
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
        if (from != channels) {
            gathered = Films.group(items.subList(0, films), names);
            from = channels;
        }
        List<Channel> entries = gathered;
        applyAll(me, items, names);
        App.UI.post(() -> { if (me == run) App.me.library.filed(channels, entries); });

        // The provider first: it knows its own files.
        long last = prefs().getLong("provided:" + id, 0);
        if ((again || System.currentTimeMillis() - last > WEEK) && !items.isEmpty() && usable()) {
            status = "Lecture des informations du fournisseur…";
            if (provider(me, items, films, shows)) prefs().edit().putLong("provided:" + id, System.currentTimeMillis()).apply();
            catalog().save();
            if (me != run) return;
            applyAll(me, items, names);
        }
        search(me, items, names, again);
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
        for (Channel f : gathered) Films.sum(f);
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

    /** What is still unknown is looked up in the file, all at once. */
    private static void search(int me, List<Channel> items, Catalog.Name[] names, boolean again) {
        Catalog k = catalog();
        status = "Lecture du catalogue…";
        String problem = null;
        File f = new File(App.me.getFilesDir(), "facts.gz");
        if (again || !f.exists() || prefs().getLong("facts", 0) < FORMAT || System.currentTimeMillis() - f.lastModified() > MONTH) {
            if (usable()) try { download(me, f); } catch (IOException | RuntimeException e) { problem = "Catalogue injoignable : " + Library.explain(e); }
            else if (!f.exists()) problem = "Pas de Wi-Fi : le catalogue sera téléchargé plus tard.";
        }
        if (!f.exists()) { status = problem; tell(me); return; }
        int day = (int) (f.lastModified() / (24L * 3600 * 1000)) + (prefs().getLong("facts", 0) >= FORMAT ? 100_000 * FORMAT : 0);
        // Several lines of the same film are one question.
        Map<String, Facts.Want> wants = new HashMap<>();
        for (int i = 0; i < names.length; i++) {
            Channel c = items.get(i);
            String id = Catalog.key(c);
            if (id == null || wants.containsKey(id)) continue;
            Catalog.Info info = k.get(id);
            if (info != null && info.asked == day && !again) continue;
            wants.put(id, new Facts.Want(names[i].title, names[i].year > 0 ? names[i].year : c.year, c.episodes != null));
        }
        if (!wants.isEmpty()) try (InputStream in = new FileInputStream(f)) {
            Facts.find(in, new ArrayList<>(wants.values()));
            if (me != run) return;
            for (Map.Entry<String, Facts.Want> e : wants.entrySet()) {
                Catalog.Info i = e.getValue().found == null ? new Catalog.Info() : e.getValue().found;
                i.asked = day;
                k.put(e.getKey(), i);
            }
            k.save();
            applyAll(me, items, names);
        } catch (IOException e) {
            f.delete(); // damaged: fetched again next time
            problem = "Catalogue abîmé : il sera téléchargé de nouveau.";
        }
        status = problem == null ? "" : problem;
        tell(me); // the home screen shows it
    }

    private static void download(int me, File f) throws IOException {
        status = "Téléchargement du catalogue (10 Mo)…";
        File tmp = new File(f.getPath() + ".tmp");
        HttpURLConnection c = new Http(null, null).open(facts, -1, -1);
        long total = 0;
        try (InputStream in = c.getInputStream(); FileOutputStream out = new FileOutputStream(tmp)) {
            byte[] b = new byte[1 << 16];
            for (int n; (n = in.read(b)) > 0;) {
                if (me != run) throw new IOException("liste changée");
                if ((total += n) > LARGEST) throw new IOException("fichier trop gros");
                out.write(b, 0, n);
            }
        } finally { c.disconnect(); }
        if (c.getContentLength() > 0 && total != c.getContentLength() || !tmp.renameTo(f)) {
            tmp.delete();
            throw new IOException("téléchargement incomplet");
        }
        // The new file may not be published yet: looked for again next time.
        prefs().edit().putLong("facts", Facts.columns(f) >= 8 ? FORMAT : 0).apply();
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
                for (Channel f : App.me.library.films) if (f.copies != null && f.url.equals(c.film) && c != f) l.add(f);
                boolean changed = false;
                for (Channel x : l) {
                    byte before = x.french;
                    if (x.copies != null) { Films.sum(x); changed |= x.french != before; continue; }
                    Titles t = Titles.parse(x.name);
                    k.apply(x, new Catalog.Name(t.title, t.year));
                    changed |= x.french != before;
                }
                if (changed) App.me.library.classified();
            });
        });
    }
}
