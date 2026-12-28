package fr.moniptv.core;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/**
 * Year, kinds and original language of nearly every known film and series, in one file made from Wikidata by tools/catalogue.
 * It is read on the device: the titles of a playlist are never sent anywhere.
 *
 * One line per title: kind (f or s), Titles.key(), year, Genres bits, language, 1 when only the French title is written so, number of Wikipedias that have an article,
 * number in Wikidata.
 */
public final class Facts {
    /** A film or series to look for. */
    public static final class Want {
        final String title;
        final int year;
        final boolean series;
        private List<Work> works;
        /** Null when nothing fits. */
        public Catalog.Info found;

        public Want(String title, int year, boolean series) {
            this.title = Titles.key(title);
            this.year = year;
            this.series = series;
        }
    }

    private static final class Work {
        int year, genres, links, id;
        boolean french;
        String language;
    }

    private Facts() {}

    /** Number of columns of the first line, 0 when it cannot be read. */
    public static int columns(java.io.File f) {
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(new java.util.zip.GZIPInputStream(new java.io.FileInputStream(f)), java.nio.charset.StandardCharsets.UTF_8))) {
            String l = r.readLine();
            return l == null ? 0 : l.split("\t", -1).length;
        } catch (IOException e) { return 0; }
    }

    public static String line(boolean series, String key, int year, int genres, String language, boolean french, int links, int id) {
        return (series ? "s" : "f") + "\t" + key + "\t" + year + "\t" + genres + "\t" + language + "\t" + (french ? 1 : 0) + "\t" + links + "\t" + id;
    }

    /** Goes through the file once and fills found. The file itself is never in memory. Returns the number of lines. */
    public static int find(InputStream gz, List<Want> wants) throws IOException {
        Map<String, List<Work>> byTitle = new HashMap<>();
        for (Want w : wants) {
            if (w.title.isEmpty()) continue;
            String k = (w.series ? "s\t" : "f\t") + w.title;
            List<Work> l = byTitle.get(k);
            if (l == null) byTitle.put(k, l = new ArrayList<>(2));
            w.works = l;
        }
        int lines = 0;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new GZIPInputStream(gz, 1 << 16), StandardCharsets.UTF_8), 1 << 16)) {
            for (String l; (l = r.readLine()) != null;) {
                lines++;
                int e = l.indexOf('\t', 2);
                List<Work> found = e < 0 ? null : byTitle.get(l.substring(0, e));
                if (found == null) continue;
                String[] p = l.split("\t", -1);
                if (p.length < 7) continue;
                try {
                    Work w = new Work();
                    w.year = Integer.parseInt(p[2]);
                    w.genres = Integer.parseInt(p[3]);
                    w.language = p[4].matches("[a-z]{2}") ? p[4] : "";
                    w.french = p[5].equals("1");
                    w.links = Integer.parseInt(p[6]);
                    if (p.length > 7) w.id = Integer.parseInt(p[7]);
                    found.add(w);
                } catch (NumberFormatException x) { /* the next lines may be right */ }
            }
        }
        for (Want w : wants) if (w.works != null) w.found = best(w);
        return lines;
    }

    /** Several works often share a title: the year decides, otherwise fame, and nothing is said when neither does. */
    private static Catalog.Info best(Want w) {
        Work first = null, second = null;
        double top = 0, next = 0;
        for (Work k : w.works) {
            int gap = w.year > 0 && k.year > 0 ? Math.abs(w.year - k.year) : 0;
            // A series may be listed by the year of its latest season.
            if (w.series ? w.year > 0 && k.year > w.year + 1 : gap > 1) continue;
            double s = (k.links + 1) / (1.0 + gap * 2);
            if (s > top) { second = first; next = top; first = k; top = s; } else if (s > next) { second = k; next = s; }
        }
        if (first == null) return null;
        Catalog.Info i = new Catalog.Info();
        boolean sure = second == null || w.year > 0 && !w.series || top >= next * 3;
        i.genres = sure ? first.genres : first.genres & second.genres;
        i.year = sure ? first.year : 0;
        i.language = sure || first.language.equals(second.language) ? first.language : "";
        if (sure) { i.fame = first.links; i.id = first.id; }
        i.titles = first.french && (sure || second.french) ? Catalog.FRENCH_TITLE : 0;
        return i;
    }
}
