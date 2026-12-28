package fr.moniptv.core;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.Reader;
import java.io.UnsupportedEncodingException;
import java.net.HttpURLConnection;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Summary, cast, poster and trailer of a film or series. Sources: TMDB when the person has given a
 * key, the Xtream provider the content comes from, then French Wikipedia for a missing summary.
 */
public final class Details {
    /** Replaced in tests. */
    public static String tmdb = "https://api.themoviedb.org/3", wikipedia = "https://fr.wikipedia.org/w/api.php", english = "https://en.wikipedia.org/w/api.php", wikidata = "https://www.wikidata.org/w/api.php";
    private static final String PICTURES = "https://image.tmdb.org/t/p/";
    private static final long MONTH = 30L * 24 * 3600 * 1000;
    private static final Pattern XTREAM = Pattern.compile("^(https?://[^/]+)/(movie|series)/([^/]+)/([^/]+)/(\\d+)(?:\\.\\w+)?$");
    private static final Pattern YOUTUBE = Pattern.compile("(?:v=|youtu\\.be/|embed/|^)([A-Za-z0-9_-]{11})(?:$|[?&#])");
    /** The first paragraph of the plot. */
    private static final Pattern STORY = Pattern.compile("(?m)^==+ *(?:Synopsis|Résumé|Intrigue|Argument|Histoire|Résumé détaillé|Présentation générale)[^=\\n]*==+ *\\n+(?:==+[^=\\n]*==+ *\\n+)?([^=\\n][^\\n]*)");
    private static final Pattern YEAR = Pattern.compile("\\b((?:19|20)\\d{2})\\b");
    private static final long DAY = 24L * 3600 * 1000, MAX_LIST = 80_000_000;
    /** Providers that did not give their list of series since the start: not asked again. */
    private static final Set<String> SILENT = new HashSet<>();

    public static final class BadKey extends IOException {
        BadKey() { super("Clé TMDB refusée"); }
    }

    public String title = "", summary = "", people = "", cast = "", genres = "", poster = "", backdrop = "", trailer = "", source = "";
    /** Something the person should know, such as a refused key. */
    public String notice = "";
    /** Year, minutes, number of seasons: 0 when unknown. Rating out of 10. */
    public int year, minutes, seasons;
    public double rating;

    public boolean isEmpty() { return summary.isEmpty() && poster.isEmpty() && cast.isEmpty() && trailer.isEmpty(); }

    // ---- Search ----

    public static Details find(String title, int year, boolean series, String url, String key, File cache, boolean fresh) throws IOException { return find(title, year, series, url, 0, key, cache, fresh); }

    /** url: address of the content, or of any episode. work: number in Wikidata, or 0. Never returns null; isEmpty() means not recognised. */
    public static Details find(String title, int year, boolean series, String url, int work, String key, File cache, boolean fresh) throws IOException {
        File f = new File(cache, Integer.toHexString((Titles.key(title) + "|" + year + "|" + series + "|" + !key.isEmpty() + (work > 0 ? "|Q" + work : "")).hashCode()) + "_" + title.length() + ".json");
        if (!fresh && f.exists() && System.currentTimeMillis() - f.lastModified() < MONTH) {
            Details d = read(f);
            if (d != null) return d;
        }
        Details d = new Details();
        IOException problem = null;
        String id = "";
        Details provider = new Details();
        try { id = provider.xtream(title, year, series, url, cache); } catch (IOException | JSONException | RuntimeException e) { /* many providers do not offer it */ }
        if (!key.isEmpty()) {
            try { d.tmdb(title, year > 0 ? year : provider.year, series, id, key); } catch (IOException e) { problem = e; } catch (JSONException e) { problem = new IOException("Réponse TMDB illisible"); }
        }
        d.complete(provider);
        if (work > 0 && (d.summary.isEmpty() || d.poster.isEmpty())) {
            Details w = new Details();
            try { w.article(work, d.summary.isEmpty()); } catch (IOException e) { problem = e; } catch (JSONException e) { /* nothing to read */ }
            d.complete(w);
            if (d.notice.isEmpty()) d.notice = w.notice;
        }
        if (d.summary.isEmpty()) {
            Details w = new Details();
            try { w.wikipedia(title, year > 0 ? year : d.year, series); } catch (IOException e) { if (problem == null) problem = e; } catch (JSONException e) { /* not found */ }
            d.complete(w);
        }
        if (d.isEmpty() && problem != null) throw problem;
        if (problem instanceof BadKey) d.notice = problem.getMessage() + " : vérifie-la dans le menu des listes.";
        if (!d.isEmpty() && problem == null) d.write(f);
        return d;
    }

    /** Takes from another source only what is missing here. */
    private void complete(Details o) {
        boolean used = summary.isEmpty() && !o.summary.isEmpty() || source.isEmpty() && !o.isEmpty();
        if (title.isEmpty()) title = o.title;
        if (summary.isEmpty()) summary = o.summary;
        if (people.isEmpty()) people = o.people;
        if (cast.isEmpty()) cast = o.cast;
        if (genres.isEmpty()) genres = o.genres;
        if (poster.isEmpty()) poster = o.poster;
        if (backdrop.isEmpty()) backdrop = o.backdrop;
        if (trailer.isEmpty()) trailer = o.trailer;
        if (year == 0) year = o.year;
        if (minutes == 0) minutes = o.minutes;
        if (seasons == 0) seasons = o.seasons;
        if (rating == 0) rating = o.rating;
        if (used && !o.source.isEmpty()) source = source.isEmpty() ? o.source : source + ", " + o.source;
    }

    // ---- TMDB ----

    /** Throws BadKey when TMDB refuses the key. */
    public static void checkKey(String key) throws IOException { get(tmdbUrl("/configuration", key), key); }

    private static String tmdbUrl(String path, String key) {
        return tmdb + path + (key.startsWith("eyJ") ? "" : (path.contains("?") ? "&" : "?") + "api_key=" + enc(key));
    }

    private static JSONObject tmdbGet(String path, String key) throws IOException, JSONException { return new JSONObject(get(tmdbUrl(path, key), key)); }

    private void tmdb(String t, int y, boolean series, String id, String key) throws IOException, JSONException {
        String kind = series ? "tv" : "movie";
        if (id.isEmpty()) id = tmdbSearch(t, y, kind, key);
        if (id.isEmpty()) return;
        JSONObject o;
        try {
            o = tmdbGet("/" + kind + "/" + id + "?language=fr-FR&append_to_response=videos,credits,translations&include_video_language=fr,en", key);
        } catch (Http.StatusException e) {
            if (e.code == 404) return;
            throw e;
        }
        title = str(o, series ? "name" : "title");
        summary = str(o, "overview");
        if (summary.isEmpty() && o.optJSONObject("translations") != null) {
            for (JSONObject l : list(o.getJSONObject("translations").optJSONArray("translations")))
                if (str(l, "iso_639_1").equals("en") && l.optJSONObject("data") != null) summary = str(l.getJSONObject("data"), "overview");
        }
        genres = names(o.optJSONArray("genres"), 4, "name");
        year = yearOf(str(o, series ? "first_air_date" : "release_date"));
        minutes = o.optInt("runtime");
        seasons = o.optInt("number_of_seasons");
        rating = o.optInt("vote_count") > 0 ? o.optDouble("vote_average", 0) : 0;
        if (!str(o, "poster_path").isEmpty()) poster = PICTURES + "w500" + str(o, "poster_path");
        if (!str(o, "backdrop_path").isEmpty()) backdrop = PICTURES + "w780" + str(o, "backdrop_path");
        JSONObject c = o.optJSONObject("credits");
        if (c != null) {
            cast = names(c.optJSONArray("cast"), 8, "name");
            List<JSONObject> crew = new ArrayList<>();
            for (JSONObject p : list(c.optJSONArray("crew"))) if (str(p, "job").equals("Director")) crew.add(p);
            people = names(new JSONArray(crew), 3, "name");
        }
        if (series) people = names(o.optJSONArray("created_by"), 3, "name");
        int best = 0;
        if (o.optJSONObject("videos") != null) for (JSONObject v : list(o.getJSONObject("videos").optJSONArray("results"))) {
            if (!str(v, "site").equals("YouTube")) continue;
            int s = (str(v, "type").equals("Trailer") ? 10 : str(v, "type").equals("Teaser") ? 5 : 1) + (str(v, "iso_639_1").equals("fr") ? 20 : 0) + (v.optBoolean("official") ? 2 : 0);
            if (s > best) { best = s; trailer = youtube(str(v, "key")); }
        }
        source = "TMDB";
    }

    private static String tmdbSearch(String t, int y, String kind, String key) throws IOException, JSONException {
        boolean tv = kind.equals("tv");
        for (int turn = 0; turn < (y > 0 ? 2 : 1); turn++) {
            String path = "/search/" + kind + "?language=fr-FR&query=" + enc(t) + (y > 0 && turn == 0 ? (tv ? "&first_air_date_year=" : "&year=") + y : "");
            String id = "";
            int best = 49;
            for (JSONObject r : list(tmdbGet(path, key).optJSONArray("results"))) {
                int s = Titles.score(t, y, str(r, tv ? "name" : "title"), str(r, tv ? "original_name" : "original_title"), yearOf(str(r, tv ? "first_air_date" : "release_date")));
                if (s > best) { best = s; id = String.valueOf(r.getLong("id")); } // results come most popular first
            }
            if (!id.isEmpty()) return id;
        }
        return "";
    }

    // ---- Provider ----

    /** Returns the TMDB number when the provider gives it, or an empty text. */
    private String xtream(String t, int y, boolean series, String url, File cache) throws IOException, JSONException {
        Matcher m = XTREAM.matcher(url);
        if (!m.matches()) return "";
        String api = m.group(1) + "/player_api.php?username=" + m.group(3) + "&password=" + m.group(4) + "&action=";
        JSONObject o = null;
        if (!series) {
            o = new JSONObject(get(api + "get_vod_info&vod_id=" + m.group(5), "")).optJSONObject("info");
        } else {
            File f = seriesList(api, cache);
            if (f != null) try (InputStream in = new FileInputStream(f)) { o = bestSeries(new InputStreamReader(new BufferedInputStream(in, 1 << 16), StandardCharsets.UTF_8), t, y); }
        }
        if (o == null) return "";
        summary = any(o, "plot", "description");
        cast = any(o, "cast", "actors");
        people = str(o, "director");
        genres = str(o, "genre");
        year = yearOf(any(o, "releasedate", "releaseDate", "release_date"));
        minutes = o.optInt("duration_secs") / 60;
        try { rating = Double.parseDouble(str(o, "rating")); } catch (NumberFormatException e) { rating = 0; }
        if (rating > 10) rating = 0;
        poster = any(o, "movie_image", "cover_big", "cover");
        JSONArray b = o.optJSONArray("backdrop_path");
        backdrop = b != null && b.length() > 0 ? b.optString(0, "") : b == null ? str(o, "backdrop_path") : "";
        if (!backdrop.startsWith("http")) backdrop = "";
        trailer = youtube(str(o, "youtube_trailer"));
        if (!isEmpty()) source = "ton fournisseur";
        String id = any(o, "tmdb_id", "tmdb");
        return id.matches("[1-9]\\d*") ? id : "";
    }

    /** A provider lists all its series at once, tens of megabytes sometimes: kept on disk for a day, never whole in memory. */
    private static File seriesList(String api, File cache) throws IOException {
        synchronized (SILENT) {
            if (SILENT.contains(api)) return null;
            File f = new File(cache, "series_" + Integer.toHexString(api.hashCode()) + ".dat");
            if (f.exists() && System.currentTimeMillis() - f.lastModified() < DAY) return f;
            cache.mkdirs();
            File tmp = new File(f.getPath() + ".tmp");
            boolean ok = false;
            try {
                HttpURLConnection c = new Http(null, null).open(api + "get_series", -1, -1);
                try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(tmp)) {
                    byte[] b = new byte[1 << 16];
                    long total = 0;
                    int n;
                    while ((n = in.read(b)) > 0) {
                        if ((total += n) > MAX_LIST) throw new IOException("Liste de séries trop longue");
                        out.write(b, 0, n);
                    }
                } finally { c.disconnect(); }
                ok = tmp.renameTo(f);
                return ok ? f : null;
            } finally {
                if (!ok) { SILENT.add(api); tmp.delete(); }
            }
        }
    }

    /** Goes through the list one series at a time and keeps the best match only. */
    static JSONObject bestSeries(Reader in, String t, int y) throws IOException, JSONException {
        String k = Titles.key(t), start = k.substring(0, Math.min(5, k.length()));
        char[] buf = new char[1 << 14];
        StringBuilder one = new StringBuilder();
        String found = null;
        int n, depth = 0, best = 49;
        boolean text = false, escaped = false, inside = false;
        while ((n = in.read(buf)) > 0) for (int i = 0; i < n; i++) {
            char c = buf[i];
            if (inside && one.length() < 200_000) one.append(c);
            if (text) {
                if (escaped) escaped = false; else if (c == '\\') escaped = true; else if (c == '"') text = false;
                continue;
            }
            if (c == '"') text = true;
            else if (c == '{' || c == '[') {
                if (depth == 1 && c == '{') { inside = true; one.setLength(0); one.append(c); }
                depth++;
            } else if (c == '}' || c == ']') {
                depth--;
                if (depth != 1 || !inside) continue;
                inside = false;
                String name = nameIn(one);
                // Cheap test first: reading titles properly is slow, and nearly all of them are other series.
                if (name == null || !Titles.key(name).contains(start)) continue;
                Titles p = Titles.parse(name);
                int year = p.year;
                if (year == 0 && y > 0) try { year = yearOf(any(new JSONObject(one.toString()), "releaseDate", "release_date")); } catch (JSONException e) { continue; }
                int score = Titles.score(t, y, p.title, null, year);
                if (score > best) { best = score; found = one.toString(); }
            }
        }
        return found == null ? null : new JSONObject(found);
    }

    private static String nameIn(StringBuilder o) throws JSONException {
        int a = o.indexOf("\"name\"");
        if (a < 0) return null;
        a += 6;
        while (a < o.length() && (o.charAt(a) == ' ' || o.charAt(a) == ':')) a++;
        if (a >= o.length() || o.charAt(a) != '"') return null;
        int e = a + 1;
        while (e < o.length() && o.charAt(e) != '"') e += o.charAt(e) == '\\' ? 2 : 1;
        return e >= o.length() ? null : new JSONArray("[" + o.substring(a, e + 1) + "]").getString(0);
    }

    // ---- Many at once, for Catalog ----

    public interface Each { void on(String url, Catalog.Info i, String name); }

    /** Start of the provider's addresses for this content, or null when it is not an Xtream one. */
    public static String api(String url) {
        Matcher m = XTREAM.matcher(url);
        return m.matches() ? m.group(1) + "/player_api.php?username=" + m.group(3) + "&password=" + m.group(4) + "&action=" : null;
    }

    /** Everything that the provider says about its films, or its series. url: number of the film; empty for a series, known by its name. */
    public static void provider(String api, boolean series, Each each) throws IOException {
        HttpURLConnection c = new Http(null, null).open(api + (series ? "get_series" : "get_vod_streams"), -1, -1);
        try (Reader in = new InputStreamReader(new BufferedInputStream(c.getInputStream(), 1 << 16), StandardCharsets.UTF_8)) {
            objects(in, t -> {
                try {
                    JSONObject o = new JSONObject(t);
                    Catalog.Info i = new Catalog.Info();
                    i.genres = Genres.of(any(o, "genre", "genres"));
                    i.year = yearOf(any(o, "releaseDate", "release_date", "releasedate", "year"));
                    if (i.genres != 0 || i.year != 0) each.on(series ? "" : str(o, "stream_id"), i, str(o, "name"));
                } catch (JSONException e) { /* the next ones may be right */ }
            });
        } finally { c.disconnect(); }
    }

    interface One { void on(String json); }

    /** The objects of a long list, one at a time. */
    static void objects(Reader in, One each) throws IOException {
        char[] buf = new char[1 << 14];
        StringBuilder one = new StringBuilder();
        int n, depth = 0;
        boolean text = false, escaped = false, inside = false;
        while ((n = in.read(buf)) > 0) for (int i = 0; i < n; i++) {
            char c = buf[i];
            if (inside && one.length() < 200_000) one.append(c);
            if (text) {
                if (escaped) escaped = false; else if (c == '\\') escaped = true; else if (c == '"') text = false;
                continue;
            }
            if (c == '"') text = true;
            else if (c == '{' || c == '[') {
                if (depth == 1 && c == '{') { inside = true; one.setLength(0); one.append(c); }
                depth++;
            } else if (c == '}' || c == ']') {
                depth--;
                if (depth == 1 && inside) { inside = false; each.on(one.toString()); }
            }
        }
    }

    // ---- Wikipedia ----

    /** Titles of the French and English articles about this work, empty when there is none. */
    private static String[] articles(int work) throws IOException, JSONException {
        JSONObject e = new JSONObject(get(wikidata + "?action=wbgetentities&format=json&formatversion=2&props=sitelinks&sitefilter=frwiki%7Cenwiki&ids=Q" + work, "")).optJSONObject("entities");
        e = e == null ? null : e.optJSONObject("Q" + work);
        e = e == null ? null : e.optJSONObject("sitelinks");
        String[] t = {"", ""};
        for (int i = 0; e != null && i < 2; i++) if (e.optJSONObject(i == 0 ? "frwiki" : "enwiki") != null) t[i] = str(e.getJSONObject(i == 0 ? "frwiki" : "enwiki"), "title");
        return t;
    }

    /** Picture at the top of an article: for a film, nearly always its poster on the English one. */
    private static String picture(String api, String title) throws IOException, JSONException {
        if (title.isEmpty()) return "";
        JSONObject q = new JSONObject(get(api + "?action=query&format=json&formatversion=2&redirects=1&prop=pageimages&piprop=thumbnail&pithumbsize=500&pilicense=any&titles=" + enc(title), "")).optJSONObject("query");
        for (JSONObject p : list(q == null ? null : q.optJSONArray("pages"))) {
            JSONObject i = p.optJSONObject("thumbnail");
            // Wide pictures are stills, portraits or logos.
            if (i != null && i.optInt("height") > i.optInt("width")) return str(i, "source");
        }
        return "";
    }

    /** Poster of a film or series known by its number in Wikidata, or an empty text. */
    public static String poster(int work) throws IOException {
        try {
            String[] t = articles(work);
            String p = picture(english, t[1]);
            return p.isEmpty() ? picture(wikipedia, t[0]) : p;
        } catch (JSONException e) { return ""; }
    }

    /** The article itself, known without searching: no other film of the same name can be taken for it. */
    private void article(int work, boolean text) throws IOException, JSONException {
        String[] t = articles(work);
        poster = picture(english, t[1]);
        if (poster.isEmpty()) poster = picture(wikipedia, t[0]);
        if (text && !t[0].isEmpty()) read(wikipedia + "?action=query&format=json&formatversion=2&redirects=1&explaintext=1&exsectionformat=wiki&prop=extracts&titles=" + enc(t[0]), true);
        if (text && summary.isEmpty() && !t[1].isEmpty()) {
            read(english + "?action=query&format=json&formatversion=2&redirects=1&explaintext=1&exintro=1&prop=extracts&titles=" + enc(t[1]), false);
            if (!summary.isEmpty()) notice = "Résumé disponible seulement en anglais.";
        }
        if (!isEmpty()) source = "Wikipédia (CC BY-SA)";
    }

    private void read(String url, boolean story) throws IOException, JSONException {
        JSONObject q = new JSONObject(get(url, "")).optJSONObject("query");
        for (JSONObject p : list(q == null ? null : q.optJSONArray("pages"))) {
            String all = str(p, "extract");
            Matcher m = STORY.matcher(all);
            int end = all.indexOf("\n==");
            summary = story && m.find() && m.group(1).length() > 60 ? start(m.group(1), 600) : start(end < 0 ? all : all.substring(0, end), 700);
        }
    }

    private void wikipedia(String t, int y, boolean series) throws IOException, JSONException {
        String common = wikipedia + "?action=query&format=json&formatversion=2&redirects=1";
        JSONObject q = new JSONObject(get(common + "&generator=search&gsrlimit=8&gsrsearch=" + enc(t + (series ? " série télévisée" : " film") + (y > 0 ? " " + y : ""))
                + "&prop=extracts%7Cdescription%7Cpageimages&exintro=1&explaintext=1&exlimit=max&piprop=thumbnail&pithumbsize=500", "")).optJSONObject("query");
        if (q == null) return;
        JSONObject page = null;
        int best = 59;
        for (JSONObject p : list(q.optJSONArray("pages"))) {
            String name = str(p, "title"), about = Text.fold(str(p, "description") + " " + start(str(p, "extract"), 300)), kind = "";
            int bracket = name.indexOf(" (");
            if (bracket > 0) { kind = Text.fold(name.substring(bracket)); name = name.substring(0, bracket); }
            boolean show = about.contains("serie") || about.contains("sitcom") || about.contains("anime") || kind.contains("serie");
            boolean film = about.contains("film") || about.contains("telefilm") || about.contains("documentaire") || kind.contains("film");
            if (series ? !show : !film || kind.contains("serie")) continue;
            Matcher n = YEAR.matcher(kind + " " + about);
            int s = Titles.score(t, y, name, null, n.find() ? Integer.parseInt(n.group(1)) : 0) - p.optInt("index");
            if (s > best) { best = s; page = p; }
        }
        if (page == null) return;
        title = str(page, "title").replaceFirst(" \\(.*$", "");
        summary = start(str(page, "extract"), 700);
        if (page.optJSONObject("thumbnail") != null) poster = str(page.getJSONObject("thumbnail"), "source");
        source = "Wikipédia (CC BY-SA)";
        // The story itself is in a section of the article; only its beginning is shown, the rest tells the ending.
        q = new JSONObject(get(common + "&prop=extracts&explaintext=1&exsectionformat=wiki&pageids=" + page.getLong("pageid"), "")).optJSONObject("query");
        for (JSONObject p : list(q == null ? null : q.optJSONArray("pages"))) {
            Matcher m = STORY.matcher(str(p, "extract"));
            if (m.find() && m.group(1).length() > 60) summary = start(m.group(1), 600);
        }
    }

    // ---- Helpers ----

    /** At most max characters, cut after a sentence. */
    static String start(String s, int max) {
        s = s.trim();
        if (s.length() <= max) return s;
        int e = Math.max(s.lastIndexOf(". ", max), s.lastIndexOf(".\n", max));
        return e > max / 3 ? s.substring(0, e + 1) : s.substring(0, s.lastIndexOf(' ', max) > 0 ? s.lastIndexOf(' ', max) : max) + "…";
    }

    static String youtube(String s) {
        Matcher m = YOUTUBE.matcher(s.trim());
        return m.find() ? m.group(1) : "";
    }

    private static int yearOf(String s) {
        Matcher m = YEAR.matcher(s);
        return m.find() ? Integer.parseInt(m.group(1)) : 0;
    }

    private static String str(JSONObject o, String k) { return o.isNull(k) || o.opt(k) instanceof JSONArray ? "" : o.optString(k, "").trim(); }

    private static String any(JSONObject o, String... keys) {
        for (String k : keys) if (!str(o, k).isEmpty()) return str(o, k);
        return "";
    }

    private static List<JSONObject> list(JSONArray a) {
        List<JSONObject> l = new ArrayList<>();
        if (a != null) for (int i = 0; i < a.length(); i++) if (a.optJSONObject(i) != null) l.add(a.optJSONObject(i));
        return l;
    }

    private static String names(JSONArray a, int max, String k) {
        StringBuilder b = new StringBuilder();
        for (JSONObject o : list(a)) {
            if (max-- == 0) break;
            b.append(b.length() > 0 ? ", " : "").append(str(o, k));
        }
        return b.toString();
    }

    private static String enc(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); } catch (UnsupportedEncodingException e) { throw new IllegalStateException(e); }
    }

    private static String get(String url, String key) throws IOException {
        Auth a = key.startsWith("eyJ") ? Auth.bearer(new java.net.URL(url), key) : null;
        HttpURLConnection c;
        try {
            c = new Http(url.startsWith(wikipedia) || url.startsWith(english) || url.startsWith(wikidata) ? Http.CONTACT_AGENT : null, null, a).open(url, -1, -1);
        } catch (Http.StatusException e) {
            if (e.code == 401 && !key.isEmpty()) throw new BadKey();
            throw e;
        }
        try (InputStream in = c.getInputStream()) { return new String(Http.readAll(in, 12_000_000), StandardCharsets.UTF_8); } finally { c.disconnect(); }
    }

    // ---- Cache ----

    private void write(File f) {
        f.getParentFile().mkdirs();
        try (OutputStream o = new FileOutputStream(f)) {
            o.write(new JSONObject().put("title", title).put("summary", summary).put("people", people).put("cast", cast).put("genres", genres).put("poster", poster)
                    .put("backdrop", backdrop).put("trailer", trailer).put("source", source).put("year", year).put("minutes", minutes).put("seasons", seasons)
                    .put("rating", rating).toString().getBytes(StandardCharsets.UTF_8));
        } catch (IOException | JSONException e) { f.delete(); }
    }

    private static Details read(File f) {
        try (InputStream in = new FileInputStream(f)) {
            JSONObject o = new JSONObject(new String(Http.readAll(in, 1_000_000), StandardCharsets.UTF_8));
            Details d = new Details();
            d.title = str(o, "title"); d.summary = str(o, "summary"); d.people = str(o, "people"); d.cast = str(o, "cast"); d.genres = str(o, "genres");
            d.poster = str(o, "poster"); d.backdrop = str(o, "backdrop"); d.trailer = str(o, "trailer"); d.source = str(o, "source");
            d.year = o.optInt("year"); d.minutes = o.optInt("minutes"); d.seasons = o.optInt("seasons"); d.rating = o.optDouble("rating", 0);
            return d;
        } catch (IOException | JSONException e) { return null; }
    }

    /** "2010 · 2 h 28 · Science-fiction · 8,4/10" */
    public String line() {
        List<String> l = new ArrayList<>();
        if (year > 0) l.add(String.valueOf(year));
        if (minutes > 0) l.add(minutes >= 60 ? minutes / 60 + " h" + (minutes % 60 > 0 ? String.format(Locale.ROOT, " %02d", minutes % 60) : "") : minutes + " min");
        if (seasons > 0) l.add(seasons + (seasons > 1 ? " saisons" : " saison"));
        if (!genres.isEmpty()) l.add(genres);
        if (rating > 0) l.add(String.format(Locale.FRENCH, "%.1f/10", rating));
        StringBuilder b = new StringBuilder();
        for (String s : l) b.append(b.length() > 0 ? " · " : "").append(s);
        return b.toString();
    }
}
