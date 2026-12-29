package fr.moniptv;

import android.content.Context;
import android.content.SharedPreferences;
import android.widget.Toast;
import fr.moniptv.core.Access;
import fr.moniptv.core.Auth;
import fr.moniptv.core.Channel;
import fr.moniptv.core.Favorites;
import fr.moniptv.core.History;
import fr.moniptv.core.Http;
import fr.moniptv.core.LogoIndex;
import fr.moniptv.core.M3uParser;
import fr.moniptv.core.Shows;
import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.HttpURLConnection;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Playlists, their channels and the favourites. All methods run on the main thread. */
public final class Library {
    public static final class Playlist {
        public String id, name, url;
        /** Empty when the list needs no login. */
        public String user = "", password = "";
        public long updated;
    }

    private static final long DAY = 24L * 3600 * 1000;

    private final Context ctx;
    private final SharedPreferences prefs;
    private final List<Playlist> playlists = new ArrayList<>();
    private final Favorites favorites;
    private String activeId;
    private int loadNumber;

    /** Contents left before the end. */
    public final History history;

    public List<Channel> channels = Collections.emptyList();
    /** One entry per series, made from the episodes in channels. */
    public List<Channel> shows = Collections.emptyList();
    /** One entry per film: its line, or an entry with several copies. See Films. */
    public List<Channel> films = Collections.emptyList();
    /** False while films still holds one entry per line. */
    public boolean filed;
    /** True while shows is being made. */
    public boolean gathering;
    /** Changes whenever channels, shows or favourites do. */
    public int version;
    public boolean loading;
    public String error;
    /** True when the server refused access: the screen then offers to type the login. */
    public boolean loginProblem;
    /** Called on the main thread when channels, loading or error changed. */
    public Runnable listener;

    Library(Context c) {
        ctx = c;
        history = new History(new File(c.getFilesDir(), "history.json"));
        prefs = c.getSharedPreferences("app", Context.MODE_PRIVATE);
        favorites = new Favorites(prefs.getString("favorites2", null), prefs.getStringSet("favorites", Collections.<String>emptySet()));
        activeId = prefs.getString("active", null);
        try {
            JSONArray a = new JSONArray(prefs.getString("playlists", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Playlist p = new Playlist();
                p.id = o.getString("id");
                p.name = o.getString("name");
                p.url = o.optString("url", "");
                p.updated = o.optLong("updated");
                p.user = o.optString("user", "");
                p.password = o.optString("password", "");
                playlists.add(p);
            }
        } catch (JSONException e) {
            playlists.clear();
        }
        if (active() != null) load(false);
    }

    public SharedPreferences prefs() { return prefs; }
    public List<Playlist> playlists() { return playlists; }

    String activeList() { return activeId == null ? "" : activeId; }

    public Playlist active() {
        for (Playlist p : playlists) if (p.id.equals(activeId)) return p;
        return null;
    }

    private void save() {
        JSONArray a = new JSONArray();
        try {
            for (Playlist p : playlists) a.put(new JSONObject().put("id", p.id).put("name", p.name).put("url", p.url).put("updated", p.updated).put("user", p.user).put("password", p.password));
        } catch (JSONException e) { throw new IllegalStateException(e); }
        prefs.edit().putString("playlists", a.toString()).putString("active", activeId).apply();
    }

    private File file(Playlist p) { return new File(ctx.getFilesDir(), "playlist_" + p.id + ".m3u"); }

    /** content is null for a web address, otherwise the opened local file. */
    public void add(String name, String url, String user, String password, InputStream content) {
        Playlist p = new Playlist();
        p.id = String.valueOf(System.currentTimeMillis());
        p.name = name;
        p.url = url;
        p.user = user;
        p.password = password;
        playlists.add(p);
        activeId = p.id;
        save();
        if (content == null) { load(true); return; }
        begin();
        int number = loadNumber;
        App.IO.execute(() -> {
            String problem = null;
            try (InputStream in = content) { copy(in, file(p)); } catch (IOException e) { problem = "Lecture du fichier impossible : " + e.getMessage(); }
            String err = problem;
            App.UI.post(() -> {
                if (number != loadNumber) return;
                if (err != null) end(Collections.<Channel>emptyList(), err);
                else load(false);
            });
        });
    }

    /** Changes the address or login, then downloads again. */
    public void edit(Playlist p, String name, String url, String user, String password) {
        // Xtream links contain the login: keep the favourites when it changes.
        String before = "/" + p.user + "/" + p.password + "/", after = "/" + user + "/" + password + "/";
        if (!p.user.isEmpty() && !user.isEmpty() && !before.equals(after)) {
            favorites.replace(before, after);
            saveFavorites();
            history.replace(before, after);
            App.IO.execute(history::save);
        }
        p.name = name;
        p.url = url;
        p.user = user;
        p.password = password;
        file(p).delete();
        activeId = p.id;
        save();
        load(true);
    }

    public void select(Playlist p) {
        activeId = p.id;
        save();
        load(false);
    }

    public void remove(Playlist p) {
        playlists.remove(p);
        file(p).delete();
        new File(ctx.getFilesDir(), "logos_" + p.id + ".txt").delete();
        if (p.id.equals(activeId)) {
            activeId = playlists.isEmpty() ? null : playlists.get(0).id;
            if (activeId != null) load(false);
            else { loadNumber++; end(Collections.<Channel>emptyList(), null); }
        }
        save();
    }

    private void begin() {
        loadNumber++;
        loading = true;
        error = null;
        loginProblem = false;
        channels = Collections.emptyList();
        shows = Collections.emptyList();
        films = Collections.emptyList();
        filed = gathering = false;
        changed();
    }

    private void end(List<Channel> l, String err) {
        loading = false;
        channels = l;
        films = new ArrayList<>();
        for (Channel c : l) if (c.type == Channel.MOVIE) films.add(c);
        filed = films.isEmpty();
        if (l.isEmpty()) shows = Collections.emptyList();
        error = err;
        changed();
    }

    public Set<String> favorites() { return favorites.urls(); }

    private void saveFavorites() { prefs.edit().putString("favorites2", favorites.json()).apply(); }

    private void changed() {
        version++;
        if (listener != null) listener.run();
    }

    /** Shows the saved copy when there is one; downloads when it is missing, a day old, or force is set. */
    public void load(boolean force) {
        Playlist p = active();
        if (p == null) return;
        begin();
        int number = loadNumber;
        File f = file(p);
        boolean web = !p.url.isEmpty();
        String url = p.url, user = p.user, password = p.password;
        boolean download = web && (force || !f.exists() || System.currentTimeMillis() - p.updated > DAY);
        App.IO.execute(() -> {
            List<Channel> l = Collections.emptyList();
            String err = null;
            boolean fresh = false, refused = false;
            Auth auth = null;
            try {
                Access access = web ? Access.of(url, user, password) : null;
                if (web) auth = access.auth;
                if (download) {
                    File tmp = new File(f.getPath() + ".tmp");
                    HttpURLConnection c = new Http(null, null, auth).open(access.url, -1, -1);
                    try (InputStream in = c.getInputStream()) { copy(in, tmp); } finally { c.disconnect(); }
                    l = parse(tmp);
                    if (l.isEmpty()) {
                        // Many servers answer a wrong password with an empty page instead of an error.
                        refused = !user.isEmpty();
                        throw new IOException(refused ? "Liste vide : identifiant ou mot de passe refusé, ou abonnement expiré." : "Aucune chaîne trouvée dans cette liste.");
                    }
                    if (!tmp.renameTo(f)) throw new IOException("Écriture impossible");
                    fresh = true;
                }
            } catch (Http.StatusException e) {
                refused = e.code == 401 || e.code == 403;
                err = !refused ? explain(e) : user.isEmpty() ? "Cette liste demande un identifiant et un mot de passe." : "Identifiant ou mot de passe refusé, ou abonnement expiré.";
            } catch (IOException | RuntimeException e) {
                err = explain(e);
            }
            String downloadProblem = err;
            if (!fresh && f.exists()) {
                try {
                    l = parse(f);
                    err = l.isEmpty() ? "Aucune chaîne trouvée dans cette liste." : null;
                } catch (IOException | RuntimeException e) { err = explain(e); }
            } else if (!fresh && err == null) {
                err = "Le fichier de cette liste est introuvable.";
            }
            if (auth != null) for (Channel c : l) if (c.auth == null) c.auth = auth;
            List<Channel> result = l;
            String problem = err;
            boolean login = refused;
            boolean ok = fresh;
            App.UI.post(() -> {
                if (ok) { p.updated = System.currentTimeMillis(); save(); }
                if (number != loadNumber) return;
                loginProblem = login && problem != null;
                end(result, problem);
                gather(result);
                // The saved copy is on screen, so say why the update failed.
                if (force && problem == null && downloadProblem != null) Toast.makeText(ctx, "Mise à jour impossible : " + downloadProblem, Toast.LENGTH_LONG).show();
            });
        });
    }

    /** The channels are already on screen; series and logos follow. */
    private void gather(List<Channel> l) {
        if (l.isEmpty()) return;
        gathering = true;
        String list = activeId;
        boolean only = playlists.size() == 1;
        history.playlist(list);
        App.IO.execute(() -> {
            boolean moved = false;
            if (favorites.follow(l, list, only)) { saveFavorites(); moved = true; }
            if (history.follow(l, list, only)) { history.save(); moved = true; }
            RecordService.follow(l, list, only);
            if (moved) App.UI.post(this::changed);
            List<Channel> series = Shows.group(l);
            App.UI.post(() -> {
                if (l != channels) return;
                gathering = false;
                shows = series;
                changed();
                findLogos(false);
                classify(false);
            });
        });
    }

    /** Year, kind and language of films and series: see Sorter. again: also asks the provider once more. */
    public void classify(boolean again) {
        Playlist p = active();
        if (p != null && !channels.isEmpty() && !gathering) Sorter.start(channels, shows, p.id, file(p), again);
    }

    /** The films of this list, gathered; null when that failed: they stay line by line. */
    void filed(List<Channel> of, List<Channel> l) {
        if (of != channels) return;
        if (l != null) films = l;
        filed = true;
        changed();
    }

    /** The entry with all copies of this film, or the line itself. */
    public Channel entry(Channel c) {
        if (c.film != null && c.copies == null) for (Channel f : films) if (f.copies != null && f.url.equals(c.film)) return f;
        return c;
    }

    /** New years, kinds or languages are known. */
    void classified() { changed(); }

    private static final String DATABASE = "https://raw.githubusercontent.com/iptv-org/database/master/data/";

    /** Completes the channels with logos from the public database. The playlist itself is never sent anywhere. */
    public void findLogos(boolean force) {
        List<Channel> l = channels;
        Playlist p = active();
        if (l.isEmpty() || p == null) return;
        File list = file(p), saved = new File(ctx.getFilesDir(), "logos_" + p.id + ".txt");
        App.SLOW.execute(() -> {
            String[] found = null, places = null;
            String problem = null;
            int count = 0;
            try {
                File a = database("channels.csv", force), b = database("logos.csv", force);
                // The search is long on a large list: its result is kept until the list or the database changes.
                String stamp = "2 " + l.size() + " " + list.lastModified() + " " + list.length() + " " + a.lastModified() + " " + b.lastModified();
                found = new String[l.size()];
                places = new String[l.size()];
                if (force || !readLogos(saved, stamp, found, places)) {
                    LogoIndex x;
                    try (InputStream c = new FileInputStream(a); InputStream d = new FileInputStream(b)) { x = new LogoIndex(c, d); }
                    // A country found by name alone counts only when the list has other contents from there.
                    Set<String> seen = new HashSet<>();
                    for (Channel c : l) seen.addAll(Arrays.asList(c.countries));
                    for (int i = 0; i < found.length; i++) {
                        Channel c = l.get(i);
                        found[i] = x.find(c);
                        String n = c.countries.length == 0 ? x.country(c) : null;
                        places[i] = n != null && (seen.isEmpty() || seen.contains(n)) ? n : null;
                    }
                    writeLogos(saved, stamp, found, places);
                }
                for (String u : found) if (u != null) count++;
            } catch (IOException | RuntimeException e) {
                found = null;
                problem = explain(e);
            }
            String[] urls = found, countries = places;
            String message = problem == null ? "Logos trouvés pour " + count + " contenus sur " + l.size() : "Recherche de logos impossible : " + problem;
            App.UI.post(() -> {
                if (force) Toast.makeText(ctx, message, Toast.LENGTH_LONG).show();
                if (urls == null) return;
                boolean moved = false;
                for (int i = 0; i < urls.length; i++) {
                    Channel c = l.get(i);
                    if (urls[i] != null) c.spareLogo = urls[i];
                    if (countries[i] != null && c.countries.length == 0) { c.countries = new String[] {countries[i]}; moved = true; }
                }
                if (l != channels) return;
                if (moved) changed(); else if (listener != null) listener.run();
            });
        });
    }

    private static boolean readLogos(File f, String stamp, String[] urls, String[] places) {
        if (!f.exists()) return false;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            if (!stamp.equals(r.readLine())) return false;
            String l;
            while ((l = r.readLine()) != null) {
                String[] p = l.split("\t", 3);
                int i = Integer.parseInt(p[0]);
                if (!p[1].isEmpty()) places[i] = p[1];
                if (!p[2].isEmpty()) urls[i] = p[2];
            }
            return true;
        } catch (IOException | RuntimeException e) {
            Arrays.fill(urls, null);
            Arrays.fill(places, null);
            return false;
        }
    }

    private static void writeLogos(File f, String stamp, String[] urls, String[] places) {
        try (Writer w = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(f), StandardCharsets.UTF_8))) {
            w.write(stamp + "\n");
            for (int i = 0; i < urls.length; i++) if (urls[i] != null || places[i] != null)
                w.write(i + "\t" + (places[i] == null ? "" : places[i]) + "\t" + (urls[i] == null ? "" : urls[i]) + "\n");
        } catch (IOException e) { f.delete(); }
    }

    private File database(String name, boolean force) throws IOException {
        File f = new File(ctx.getFilesDir(), name);
        if (f.exists() && !force && System.currentTimeMillis() - f.lastModified() < 7 * DAY) return f;
        File tmp = new File(f.getPath() + ".tmp");
        try {
            HttpURLConnection c = new Http(null, null).open(DATABASE + name, -1, -1);
            try (InputStream in = c.getInputStream()) { copy(in, tmp); } finally { c.disconnect(); }
            if (!tmp.renameTo(f)) throw new IOException("Écriture impossible");
        } catch (IOException e) {
            if (!f.exists() || force) throw e; // otherwise the old copy will do
        }
        return f;
    }

    public static String explain(Throwable e) {
        if (e instanceof UnknownHostException) return "Pas de connexion Internet, ou adresse introuvable.";
        if (e instanceof java.net.SocketTimeoutException) return "Le serveur ne répond pas.";
        if (e instanceof javax.net.ssl.SSLException) return "Connexion sécurisée refusée : vérifie la date de l'appareil. Un Android ancien peut aussi ne pas reconnaître le site.";
        if (e instanceof java.net.MalformedURLException) return "Adresse invalide.";
        return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
    }

    private static List<Channel> parse(File f) throws IOException {
        try (InputStream in = new BufferedInputStream(new FileInputStream(f))) { return new M3uParser().parse(in); }
    }

    private static void copy(InputStream in, File to) throws IOException {
        try (OutputStream out = new FileOutputStream(to)) {
            byte[] b = new byte[1 << 16];
            int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
        }
    }

    public boolean isFavorite(Channel c) { return favorites.has(c); }

    public boolean toggleFavorite(Channel c) {
        boolean now = favorites.toggle(c, activeId == null ? "" : activeId);
        version++;
        saveFavorites();
        return now;
    }
}
