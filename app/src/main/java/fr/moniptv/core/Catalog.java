package fr.moniptv.core;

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
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** What was learned about films and series: year, kinds, language. Kept from one start to the next. Usable from any thread. */
public final class Catalog {
    /** Info.titles: the playlist writes the French title although the original one is different. */
    public static final int FRENCH_TITLE = 1;
    /** Language found in the video, or given by the person, who is always right. In this order: the higher wins. */
    public static final int NOTHING = -1, HEARD_NO = 0, HEARD_YES = 1, SAID_NO = 2, SAID_YES = 3;

    public static final class Info {
        public int year, genres, titles;
        /** Number of Wikipedias that write about it, and its number in Wikidata. 0 when unknown. */
        public int fame, id;
        /** Original language, two letters, or an empty text. */
        public String language = "";
        /** Day of the file of Facts that was searched, 0 for never. */
        public int asked;

        public boolean complete() { return year > 0 && genres != 0; }

        /** Adds what is missing here. */
        void add(Info o) {
            if (year == 0) year = o.year;
            if (genres == 0) genres = o.genres;
            if (titles == 0) titles = o.titles;
            if (language.isEmpty()) language = o.language;
            if (o.id > 0) { id = o.id; fame = o.fame; }
            asked = Math.max(asked, o.asked);
        }
    }

    private final File file;
    private final Map<String, Info> infos = new HashMap<>();
    private final Map<String, Integer> heard = new HashMap<>();
    private boolean changed;

    public Catalog(File f) {
        file = f;
        if (!f.exists()) return;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            for (String l; (l = r.readLine()) != null;) try {
                String[] p = l.split("\t", -1);
                if (p[0].equals("H")) { heard.put(p[1], Integer.parseInt(p[2])); continue; }
                Info i = new Info();
                i.year = Integer.parseInt(p[2]);
                i.genres = Integer.parseInt(p[3]);
                i.titles = Integer.parseInt(p[4]);
                i.language = p[5];
                i.asked = Integer.parseInt(p[6]);
                if (p.length > 8) {
                    i.fame = Integer.parseInt(p[7]);
                    i.id = Integer.parseInt(p[8]);
                }
                infos.put(p[1], i);
            } catch (RuntimeException e) { /* a damaged line */ }
        } catch (IOException e) { /* starts again */ }
    }

    public synchronized Info get(String key) { return key == null ? null : infos.get(key); }

    public synchronized void put(String key, Info i) {
        if (key == null) return;
        Info old = infos.get(key);
        if (old == null) infos.put(key, i); else old.add(i);
        changed = true;
    }

    /** what: NOTHING to forget. What the video says never replaces what the person said. */
    public synchronized void heard(String place, int what) {
        Integer old = heard.get(place);
        if (what == NOTHING) heard.remove(place);
        else if (old != null && old >= SAID_NO && what < SAID_NO) return;
        else heard.put(place, what);
        changed = true;
    }

    /** One of the values above. For a series: French as soon as one version is. */
    public synchronized int heard(Channel c) {
        if (c.episodes == null) return value(place(c));
        int all = value(c.url + "|");
        for (String v : Shows.versions(c)) all = Math.max(all, value(c.url + "|" + v));
        return all;
    }

    private int value(String place) {
        Integer v = heard.get(place);
        return v == null ? NOTHING : v;
    }

    /** One film of the list, or one version of a series. */
    public static String place(Channel c) {
        if (c.episodes != null) return c.url + "|";
        return c.show != null ? c.show + "|" + (c.version == null ? "" : c.version) : "=" + Text.fold(c.name).replace('\t', ' ') + "|" + c.country();
    }

    /** The key under which a film or a whole series is described. */
    public static String key(Channel c) { return c.copies != null ? key(c.copies.get(0)) : c.episodes != null ? c.url : c.type == Channel.MOVIE ? Shows.id(c) : null; }

    public synchronized void save() {
        if (!changed) return;
        File tmp = new File(file.getPath() + ".tmp");
        try (Writer w = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(tmp), StandardCharsets.UTF_8))) {
            for (Map.Entry<String, Integer> e : heard.entrySet()) w.write("H\t" + e.getKey() + "\t" + e.getValue() + "\n");
            for (Map.Entry<String, Info> e : infos.entrySet()) {
                Info i = e.getValue();
                w.write("I\t" + e.getKey().replace('\t', ' ') + "\t" + i.year + "\t" + i.genres + "\t" + i.titles + "\t" + i.language + "\t" + i.asked + "\t" + i.fame + "\t" + i.id + "\n");
            }
        } catch (IOException e) { tmp.delete(); return; }
        if (tmp.renameTo(file)) changed = false;
    }

    // ---- Applying ----

    /** Title and year of films, read once: this is slow on a TV box. */
    public static final class Name {
        public final String title;
        public final int year;
        public Name(String t, int y) { title = t; year = y; }
    }

    /** Fills year, genres and french. The neighbours of a category are looked at afterwards, by French.spread(). */
    public void apply(Channel c, Name n) {
        Info i = get(key(c));
        int g = i == null ? 0 : i.genres;
        if (g == 0) for (String s : c.groups) g |= Genres.of(s);
        c.genres = g;
        c.year = (short) (n.year > 0 ? n.year : i == null ? 0 : i.year);
        c.fame = (short) (i == null ? 0 : i.fame);
        c.work = i == null ? 0 : i.id;
        c.made = i != null && i.language.equals("fr");
        c.french = (byte) French.of(c, n.title, i, heard(c));
    }
}
