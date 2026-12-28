import fr.moniptv.core.Catalog;
import fr.moniptv.core.Facts;
import fr.moniptv.core.Genres;
import fr.moniptv.core.Titles;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.GZIPOutputStream;

/**
 * Makes the file that fr.moniptv.core.Facts reads, from Wikidata (CC0): BuildCatalogue <output.gz>.
 * Run once a month by .github/workflows/catalogue.yml, never by the app.
 */
public class BuildCatalogue {
    /** The new service first; the old one stops in June 2027. A query that is refused is cut into shorter periods. */
    static final String[] SERVICES = {"https://query-next.wikidata.org/sparql", "https://qlever.dev/api/wikidata", "https://query.wikidata.org/sparql"};
    static final String AGENT = "MonIPTV-catalogue/1.0 (https://github.com/woam-wooaam/IPTV-app)";
    static final String PREFIX = "PREFIX wd: <http://www.wikidata.org/entity/> PREFIX wdt: <http://www.wikidata.org/prop/direct/> PREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#> "
            + "PREFIX skos: <http://www.w3.org/2004/02/skos/core#> PREFIX wikibase: <http://wikiba.se/ontology#> PREFIX xsd: <http://www.w3.org/2001/XMLSchema#> ";
    /** Film, short, animated, television, documentary, 3D, anime, silent... and the kinds of series. */
    static final String FILMS = "wd:Q11424 wd:Q24862 wd:Q202866 wd:Q506240 wd:Q93204 wd:Q229390 wd:Q20650540 wd:Q29168811 wd:Q226730 wd:Q17517379 wd:Q24869 wd:Q130232 wd:Q157443 wd:Q200092 wd:Q188473 wd:Q471839 wd:Q959790 wd:Q1054574 wd:Q319221 wd:Q2484376 wd:Q645928",
            SERIES = "wd:Q5398426 wd:Q1259759 wd:Q63952888 wd:Q581714 wd:Q15416 wd:Q117467246 wd:Q526877 wd:Q21188110 wd:Q1366112 wd:Q399811 wd:Q23739 wd:Q431102 wd:Q182415 wd:Q62018250 wd:Q100269041";

    static final class Work {
        int year, links, genres;
        String language = "";
        final Set<String> languages = new TreeSet<>();
        final Set<String> french = new LinkedHashSet<>(), other = new LinkedHashSet<>();
    }

    static int service;

    public static void main(String[] a) throws Exception {
        long start = System.currentTimeMillis();
        List<String> lines = new ArrayList<>();
        int films = collect(false, lines), series = collect(true, lines);
        Collections.sort(lines);
        File out = new File(a[0]);
        try (Writer w = new BufferedWriter(new OutputStreamWriter(new GZIPOutputStream(new FileOutputStream(out)), StandardCharsets.UTF_8))) { for (String l : lines) w.write(l + "\n"); }
        System.out.printf("%d films, %d séries, %d titres, %d octets, %d s%n", films, series, lines.size(), out.length(), (System.currentTimeMillis() - start) / 1000);

        // Never replace a good file by a poor one.
        String[][] known = {{"Heat", "1995", "f"}, {"Les Évadés", "1994", "f"}, {"La Haine", "0", "f"}, {"Le Fabuleux Destin d'Amélie Poulain", "0", "f"}, {"Inception", "2010", "f"}, {"The Dark Knight", "2008", "f"}, {"Intouchables", "2011", "f"},
                {"Dune", "2021", "f"}, {"Dark", "2017", "s"}, {"Breaking Bad", "0", "s"}, {"La casa de papel", "0", "s"}, {"Kaamelott", "0", "s"}, {"Game of Thrones", "0", "s"}, {"Lupin", "2021", "s"}, {"Le Roi lion", "1994", "f"}, {"Retour vers le futur", "0", "f"}};
        List<Facts.Want> wants = new ArrayList<>();
        for (String[] k : known) wants.add(new Facts.Want(k[0], Integer.parseInt(k[1]), k[2].equals("s")));
        try (InputStream in = new FileInputStream(out)) { Facts.find(in, wants); }
        int good = 0;
        for (int i = 0; i < known.length; i++) {
            Catalog.Info f = wants.get(i).found;
            System.out.println(known[i][0] + " -> " + (f == null ? "inconnu" : f.year + ", " + Genres.text(f.genres, 5) + ", langue " + f.language + (f.titles == Catalog.FRENCH_TITLE ? ", titre français" : "") + ", Q" + f.id + ", " + f.fame + " Wikipédias"));
            if (f != null && f.year > 0 && f.genres != 0) good++;
        }
        if (films < 80_000 || series < 10_000 || good < known.length * 3 / 4) throw new IOException("Catalogue trop pauvre : " + good + " titres reconnus sur " + known.length);
    }

    static int collect(boolean series, List<String> lines) throws Exception {
        Map<String, Work> works = new HashMap<>();
        int now = Calendar.getInstance().get(Calendar.YEAR) + 2;
        String base = "VALUES ?c { " + (series ? SERIES : FILMS) + " } ?f wdt:P31 ?c ; " + (series ? "wdt:P580|wdt:P577" : "wdt:P577") + " ?d . FILTER(?d >= \"%1$04d-01-01T00:00:00Z\"^^xsd:dateTime && ?d < \"%2$04d-01-01T00:00:00Z\"^^xsd:dateTime) ";
        all(now, "SELECT ?f (MIN(YEAR(?d)) AS ?y) (MAX(?n) AS ?l) WHERE { " + base + " ?f wikibase:sitelinks ?n . } GROUP BY ?f", r -> {
            int y = (int) Double.parseDouble(r[1]), n = (int) Double.parseDouble(r[2]);
            Work w = works.get(r[0]);
            if (w == null) works.put(r[0], w = new Work());
            w.year = w.year == 0 ? y : Math.min(w.year, y);
            w.links = n;
        });
        System.out.println((series ? "séries" : "films") + " datés : " + works.size());
        all(now, "SELECT DISTINCT ?f ?t WHERE { " + base + " ?f rdfs:label ?t . FILTER(LANG(?t) = \"fr\") }", r -> title(works, r, true));
        all(now, "SELECT DISTINCT ?f ?t WHERE { " + base + " ?f skos:altLabel ?t . FILTER(LANG(?t) = \"fr\") }", r -> title(works, r, true));
        all(now, "SELECT DISTINCT ?f ?t WHERE { " + base + " ?f rdfs:label ?t . FILTER(LANG(?t) = \"en\") }", r -> title(works, r, false));
        all(now, "SELECT DISTINCT ?f ?t WHERE { " + base + " ?f wdt:P1476 ?t . }", r -> title(works, r, false));
        all(now, "SELECT DISTINCT ?f ?i WHERE { " + base + " ?f wdt:P364 ?o . ?o wdt:P218 ?i . }", r -> {
            Work w = works.get(r[0]);
            if (w != null && r[1].matches("[a-z]{2}")) w.languages.add(r[1]);
        });
        Set<String> france = new HashSet<>();
        all(now, "SELECT DISTINCT ?f WHERE { " + base + " ?f wdt:P495 wd:Q142 . }", r -> france.add(r[0]));
        for (Map.Entry<String, Work> e : works.entrySet()) {
            Set<String> l = e.getValue().languages;
            if (l.isEmpty()) continue;
            // A few words of French in an American film do not make it a French one.
            e.getValue().language = l.contains("fr") && (l.size() == 1 || france.contains(e.getKey())) ? "fr" : l.contains("en") ? "en" : l.iterator().next().equals("fr") && l.size() > 1 ? new ArrayList<>(l).get(1) : l.iterator().next();
        }
        Map<String, Integer> kinds = new HashMap<>();
        Map<String, String> names = new HashMap<>();
        all(now, "SELECT DISTINCT ?g ?t WHERE { " + base + " ?f wdt:P136 ?g . ?g rdfs:label ?t . FILTER(LANG(?t) = \"fr\" || LANG(?t) = \"en\") }", r -> {
            Integer k = kinds.get(r[0]);
            kinds.put(r[0], (k == null ? 0 : k) | Genres.of(r[1].replaceAll("(?i)\\b(film|films|série|series|television|télévisée|de|du|d')\\b", " ")));
            names.put(r[0], r[1]);
        });
        Map<String, Integer> unknown = new HashMap<>();
        all(now, "SELECT DISTINCT ?f ?g WHERE { " + base + " ?f wdt:P136 ?g . }", r -> {
            Work w = works.get(r[0]);
            Integer k = kinds.get(r[1]);
            if (w != null && k != null) w.genres |= k;
            if (k == null || k == 0) unknown.merge(names.getOrDefault(r[1], r[1]), 1, Integer::sum);
        });
        List<Map.Entry<String, Integer>> u = new ArrayList<>(unknown.entrySet());
        u.sort((x, y) -> y.getValue() - x.getValue());
        System.out.println("genres non reconnus : " + u.subList(0, Math.min(25, u.size())));

        int kept = 0, withKind = 0, withLanguage = 0;
        for (Map.Entry<String, Work> at : works.entrySet()) {
            Work w = at.getValue();
            int id = Integer.parseInt(at.getKey().substring(1));
            // Without any article nor kind there is nothing to learn from it.
            if (w.genres == 0 && w.language.isEmpty() && w.links == 0) continue;
            Set<String> other = keys(w.other), french = keys(w.french);
            kept++;
            if (w.genres != 0) withKind++;
            if (!w.language.isEmpty()) withLanguage++;
            for (String k : french) lines.add(Facts.line(series, k, w.year, w.genres, w.language, !other.contains(k) && !other.isEmpty(), w.links, id));
            for (String k : other) if (!french.contains(k)) lines.add(Facts.line(series, k, w.year, w.genres, w.language, false, w.links, id));
        }
        System.out.println("gardés : " + kept + ", avec genre : " + withKind + ", avec langue : " + withLanguage);
        return kept;
    }

    static void title(Map<String, Work> works, String[] r, boolean french) {
        Work w = works.get(r[0]);
        if (w != null) (french ? w.french : w.other).add(r[1]);
    }

    /** Written as the app will write the titles of a playlist. */
    static Set<String> keys(Set<String> titles) {
        Set<String> l = new LinkedHashSet<>();
        for (String t : titles) {
            String k = Titles.key(t.replaceFirst(" \\((film|série|telefilm|téléfilm|TV series|[^)]*\\d{4}[^)]*)\\)$", ""));
            if (!k.isEmpty() && k.length() < 120) l.add(k);
        }
        return l;
    }

    // ---- Questions ----

    interface Row { void on(String[] r) throws Exception; }

    static void all(int now, String query, Row each) throws Exception {
        for (int[] p : new int[][] {{1880, 1950}, {1950, 1980}, {1980, 2000}, {2000, 2010}, {2010, 2018}, {2018, now + 1}}) period(p[0], p[1], query, each, 0);
    }

    static void period(int from, int to, String query, Row each, int depth) throws Exception {
        List<String[]> rows;
        try { rows = ask(PREFIX + String.format(query, from, to)); } catch (IOException e) {
            if (to - from <= 1) throw e;
            System.out.println("période " + from + "-" + to + " coupée en deux : " + e.getMessage());
            int half = (from + to) / 2;
            period(from, half, query, each, depth + 1);
            period(half, to, query, each, depth + 1);
            return;
        }
        for (String[] r : rows) try { each.on(r); } catch (NumberFormatException | ArrayIndexOutOfBoundsException e) { /* an odd date */ }
    }

    static List<String[]> ask(String query) throws Exception {
        IOException last = null;
        for (int turn = 0; turn < SERVICES.length * 2; turn++) {
            String s = SERVICES[(service + turn / 2) % SERVICES.length];
            try {
                List<String[]> l = post(s, query);
                service = (service + turn / 2) % SERVICES.length; // the one that answers is asked first next time
                return l;
            } catch (IOException e) {
                last = e;
                if (turn < 2 || turn % 2 == 0) System.out.println(s + " : " + e.getMessage());
                Thread.sleep(String.valueOf(e.getMessage()).contains("429") ? 60_000 : 3000);
            }
        }
        throw last;
    }

    static List<String[]> post(String service, String query) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(service).openConnection();
        c.setConnectTimeout(20_000);
        c.setReadTimeout(180_000);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("User-Agent", AGENT);
        c.setRequestProperty("Accept", "text/csv");
        c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        try (OutputStream o = c.getOutputStream()) { o.write(("query=" + URLEncoder.encode(query, "UTF-8")).getBytes(StandardCharsets.UTF_8)); }
        int code = c.getResponseCode();
        if (code != 200) {
            String why = "";
            try (InputStream e = c.getErrorStream()) { if (e != null) why = new String(e.readNBytes(300), StandardCharsets.UTF_8).replaceAll("\\s+", " "); }
            throw new IOException("réponse " + code + " " + why);
        }
        String type = String.valueOf(c.getContentType());
        if (!type.contains("csv")) throw new IOException("réponse de type " + type);
        List<String[]> l = csv(new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8), 1 << 16));
        if (l.isEmpty()) throw new IOException("réponse vide");
        l.remove(0); // names of the columns
        for (String[] r : l) for (int i = 0; i < r.length; i++) if (r[i].startsWith("http://www.wikidata.org/entity/")) r[i] = r[i].substring(31);
        // An error in the middle of an answer that began well is written into it.
        if (!l.isEmpty()) for (String x : l.get(l.size() - 1)) if (x.contains("Exception")) throw new IOException("réponse coupée");
        return l;
    }

    static List<String[]> csv(Reader in) throws IOException {
        List<String[]> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder b = new StringBuilder();
        boolean quoted = false;
        for (int c, before = 0; (c = in.read()) >= 0; before = c) {
            if (quoted) { if (c == '"') quoted = false; else b.append((char) c); continue; }
            if (c == '"') { if (before == '"') b.append('"'); quoted = true; }
            else if (c == ',') { row.add(b.toString()); b.setLength(0); }
            else if (c == '\n') { row.add(b.toString()); b.setLength(0); rows.add(row.toArray(new String[0])); row.clear(); }
            else if (c != '\r') b.append((char) c);
        }
        if (b.length() > 0 || !row.isEmpty()) { row.add(b.toString()); rows.add(row.toArray(new String[0])); }
        return rows;
    }
}
