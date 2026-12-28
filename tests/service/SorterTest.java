package fr.moniptv;

import com.sun.net.httpserver.HttpServer;
import fr.moniptv.core.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;

/** Classifying: the clues, then the real Sorter with a stand-in provider and a stand-in TMDB. */
public class SorterTest {
    static final List<String> asked = Collections.synchronizedList(new ArrayList<>());
    static volatile int status = 200;
    static int bad;

    static void check(String what, boolean ok) { if (!ok) bad++; System.out.println((ok ? "ok     " : "ECHEC  ") + what); }

    static Channel film(String name, String url, String group, String... countries) {
        Channel c = new Channel();
        c.name = name;
        c.url = url;
        c.type = Channel.MOVIE;
        c.groups = group == null ? new String[0] : new String[] {group};
        c.countries = countries;
        return c;
    }

    static int french(String name, String group, String... countries) { return French.of(film(name, "u", group, countries), Titles.parse(name).title, null, Catalog.NOTHING); }
    static String kinds(String s) { return Genres.text(Genres.of(s), 9); }

    interface Test { boolean ok(); }
    static void wait(String what, Test t) throws Exception {
        for (int i = 0; i < 1000 && !t.ok(); i++) Thread.sleep(10);
        check(what, t.ok());
    }

    public static void main(String[] a) throws Exception {
        check("genres des catégories", kinds("FR | ACTION & AVENTURE").equals("Action, Aventure") && kinds("Sci-Fi, Horror").equals("Science-fiction, Horreur") && kinds("FILMS D'ÉPOUVANTE").equals("Horreur") && kinds("Dessins animés").equals("Animation")
                && kinds("Comédie dramatique").equals("Comédie, Drame") && kinds("NETFLIX").isEmpty() && kinds("STAR WARS").isEmpty() && kinds("WARNER").isEmpty() && kinds("Guerre").equals("Guerre") && kinds("Transports").isEmpty());
        check("genres TMDB", Genres.text(Genres.tmdb(10759), 9).equals("Action, Aventure") && Genres.text(Genres.tmdb(878), 9).equals("Science-fiction") && Genres.tmdb(1) == 0);

        String[][] sure = {{"Heat VF", null}, {"Dune FRENCH 1080p", null}, {"Heat", "FILMS VF"}, {"Le Dîner TRUEFRENCH", null}};
        for (String[] s : sure) check("sûr : " + s[0], french(s[0], s[1]) == French.YES);
        check("pays France", french("Heat", null, "FR") == French.YES);
        check("VOSTFR", french("Heat VOSTFR", null, "FR") == French.SUBTITLED && french("Heat", "SERIES VOSTFR", "FR") == French.SUBTITLED);
        for (String s : new String[] {"Les Évadés", "Le Père Noël est une ordure", "La Vie est belle", "Retour vers le futur", "L'Homme qui murmurait", "Bienvenue chez les Ch'tis", "Un prophète et son frère", "Le Cœur des hommes", "Le Roi Lion"}) check("probable : " + s, french(s, null) == French.LIKELY);
        for (String s : new String[] {"The Dark Knight", "Heat", "La casa de papel", "L'amica geniale", "Das Leben des Brian", "El laberinto del fauno", "O Auto da Compadecida", "Gladiator II", "Don't Look Up", "La La Land", "Assassin's Creed", "The Secret Life of Pets", "Le Mans '66"}) check("on ne sait pas : " + s, french(s, null) == French.UNKNOWN);
        check("catégorie en français", french("Heat", "Comédies") == French.LIKELY && french("Heat", "COMEDY") == French.UNKNOWN);
        check("autre langue", french("Heat", null, "XA") == French.OTHER && french("مسلسل", null) == French.OTHER && french("Брат", null) == French.OTHER && french("Les Évadés", null, "DE") == French.OTHER);
        check("Belgique, Canada : selon le titre", french("Le Roi Lion", null, "BE") == French.LIKELY && french("Heat", null, "CA") == French.UNKNOWN);
        check("MULTI", french("Heat MULTI", null) == French.LIKELY);
        Channel h = film("Heat", "u", null);
        check("ce que dit la vidéo ou la personne", French.of(h, "Heat", null, Catalog.HEARD_YES) == French.YES && French.of(h, "Heat", null, Catalog.HEARD_NO) == French.OTHER && French.of(film("Heat VF", "u", null), "Heat", null, Catalog.HEARD_NO) == French.YES && French.of(film("Heat VF", "u", null), "Heat", null, Catalog.SAID_NO) == French.OTHER);
        List<Channel> shelf = new ArrayList<>();
        for (int i = 0; i < 12; i++) { Channel c = film("x" + i, "u" + i, "NETFLIX"); c.french = (byte) (i < 9 ? French.YES : French.UNKNOWN); shelf.add(c); }
        French.spread(shelf);
        check("voisins de catégorie", shelf.get(11).french == French.LIKELY);

        File f = new File(a[0], "k.txt");
        Catalog k = new Catalog(f);
        Catalog.Info i = new Catalog.Info();
        i.year = 1995; i.genres = 65; i.language = "en"; i.asked = 7;
        k.put("film:heat", i);
        k.heard("=heat|", Catalog.SAID_YES);
        k.heard("=heat|", Catalog.HEARD_NO);
        k.save();
        k = new Catalog(f);
        check("gardé au redémarrage", k.get("film:heat").year == 1995 && k.get("film:heat").genres == 65 && k.get("film:heat").language.equals("en") && k.get("film:heat").asked == 7 && k.heard(film("Heat", "u", null)) == Catalog.SAID_YES);

        // The whole work
        HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        s.setExecutor(java.util.concurrent.Executors.newCachedThreadPool(r -> { Thread t = new Thread(r); t.setDaemon(true); return t; }));
        s.createContext("/", x -> {
            String q = String.valueOf(x.getRequestURI().getRawQuery()), p = x.getRequestURI().getPath(), body = "[]";
            asked.add(p + " " + URLDecoder.decode(q, "UTF-8").replaceAll(".*(query|action)=([^&]*).*", "$2"));
            if (p.equals("/player_api.php") && q.contains("get_vod_streams")) body = "[{\"num\":1,\"name\":\"Heat\",\"stream_id\":11,\"genre\":\"Crime, Drama\",\"release_date\":\"1995-12-15\"},{\"name\":\"rien\",\"stream_id\":12},{\"stream_id\":\"13\",\"name\":\"a \\\"{\\\" b\",\"genre\":\"Comédie\"}]";
            else if (p.equals("/player_api.php")) body = "[{\"name\":\"FR| Dark (2017)\",\"genre\":\"Science-Fiction, Drama\",\"releaseDate\":\"2017-12-01\"},{\"name\":\"Casa\",\"genre\":\"Drama\",\"releaseDate\":\"2016-01-01\"}]";
            else if (p.endsWith("/movie") && q.contains("Shawshank")) body = "{\"results\":[{\"id\":1,\"title\":\"Les Évadés\",\"original_title\":\"The Shawshank Redemption\",\"release_date\":\"1994-09-23\",\"genre_ids\":[18,80],\"original_language\":\"en\"}]}";
            else if (p.endsWith("/movie") && q.contains("Amelie")) body = "{\"results\":[{\"id\":2,\"title\":\"Amelie\",\"original_title\":\"Amelie\",\"release_date\":\"2001-04-25\",\"genre_ids\":[35,10749],\"original_language\":\"fr\"}]}";
            else body = "{\"results\":[]}";
            byte[] b = body.getBytes(StandardCharsets.UTF_8);
            x.sendResponseHeaders(status, b.length);
            x.getResponseBody().write(b);
            x.close();
        });
        s.start();
        String base = "http://127.0.0.1:" + s.getAddress().getPort();
        Details.tmdb = base + "/3";
        App.me = new App();
        App.me.files = new File(a[0], "files");
        App.me.files.mkdirs();
        File list = new File(a[0], "list.m3u");
        Files.write(list.toPath(), new byte[10]);
        String m = base + "/movie/u/p/";
        Channel heat = film("Heat", m + "11.mkv", null), none = film("Zzz", m + "12.mkv", "FILMS D'ACTION"), fun = film("Truc (1999)", m + "13.mkv", null), shaw = film("Shawshank Redemption, The Shawshank Redemption", m + "14.mkv", null), amelie = film("Amelie", m + "15.mkv", null), amelie2 = film("Amelie [4K]", m + "16.mkv", null);
        shaw.name = "The Shawshank Redemption";
        List<Channel> all = new ArrayList<>(Arrays.asList(heat, none, fun, shaw, amelie, amelie2));
        for (int e = 1; e < 3; e++) { Channel c = film("FR| Dark S01E0" + e, base + "/series/u/p/9" + e + ".mkv", null, "FR"); c.type = Channel.SERIES; all.add(c); }
        for (int e = 1; e < 3; e++) { Channel c = film("Casa S01E0" + e, base + "/series/u/p/8" + e + ".mkv", null); c.type = Channel.SERIES; all.add(c); }
        List<Channel> shows = Shows.group(all);
        App.me.library.shows = shows;
        Channel dark = shows.get(0), casa = shows.get(1);

        Sorter.start(all, shows, "p", list, false);
        wait("sans clé : fournisseur seul", () -> heat.year == 1995 && casa.year == 2016 && Sorter.status().isEmpty());
        check("films du fournisseur", Genres.text(heat.genres, 9).equals("Policier, Drame") && Genres.text(fun.genres, 9).equals("Comédie") && fun.year == 1999 && Genres.text(none.genres, 9).equals("Action") && none.year == 0);
        check("séries du fournisseur", Genres.text(dark.genres, 9).equals("Drame, Science-fiction") && dark.year == 2017 && dark.french == French.YES && casa.french == French.UNKNOWN);
        check("TMDB pas dérangé", asked.size() == 2);

        DetailActivity.key = "abc";
        asked.clear();
        PlayerActivity.playing = "x";
        Sorter.start(all, shows, "p", list, false);
        Thread.sleep(500);
        check("laisse passer une vidéo", asked.isEmpty());
        PlayerActivity.playing = null;
        wait("TMDB complète", () -> amelie.year == 2001 && Sorter.status().isEmpty());
        check("une question par film : " + asked, Collections.frequency(asked, "/3/search/movie Amelie") == 1 && !asked.toString().contains("get_vod") && !asked.toString().contains("Dark"));
        check("deux qualités, même film", amelie2.year == 2001 && amelie2.genres == amelie.genres && amelie.french == French.LIKELY);
        check("titre anglais d'un film qui a un titre français", shaw.year == 1994 && shaw.french == French.UNKNOWN);
        asked.clear();
        Sorter.start(all, shows, "p", list, false);
        wait("rien n'est redemandé", () -> Sorter.status().isEmpty());
        Thread.sleep(300);
        check("rien n'est redemandé", asked.isEmpty());

        Channel e1 = casa.episodes.get(0);
        Sorter.heard(e1, Arrays.asList("en", "fr"));
        wait("son entendu dans un épisode : la série", () -> casa.french == French.YES);
        Sorter.heard(heat, Arrays.asList("und"));
        Thread.sleep(100);
        check("son sans langue : rien", heat.french == French.UNKNOWN || heat.french == French.OTHER);
        Sorter.say(casa, Catalog.SAID_NO);
        wait("corrigé à la main", () -> casa.french == French.OTHER);
        Sorter.heard(e1, Arrays.asList("fr"));
        Thread.sleep(200);
        check("la main l'emporte", casa.french == French.OTHER);

        status = 401;
        all.add(film("Inconnu total", m + "17.mkv", null));
        Files.write(list.toPath(), new byte[11]);
        Sorter.start(all, shows, "p", list, false);
        wait("clé refusée : dit et arrêté", () -> Sorter.status().contains("refusée"));
        status = 500;
        android.net.ConnectivityManager.metered = true;
        Sorter.start(all, shows, "p", list, true);
        wait("données mobiles : attend", () -> Sorter.status().contains("Wi-Fi"));
        check("pas d'erreur", App.errors.isEmpty());

        // A very large list, without the help of the compiler, as on a TV box.
        List<Channel> big = new ArrayList<>();
        for (int n = 0; n < 40_000; n++) big.add(film((n % 3 == 0 ? "FR - " : "") + "Le Film numero " + n + " (" + (1960 + n % 60) + ") [1080p]", m + n + ".mkv", "FR | ACTION " + n % 40, n % 3 == 0 ? new String[] {"FR"} : new String[0]));
        for (int turn = 0; turn < 2; turn++) {
            long t = System.nanoTime();
            Sorter.start(big, new ArrayList<>(), "big", list, false);
            Channel last = big.get(big.size() - 1);
            while (!Sorter.status().contains("Wi-Fi") || last.year == 0) Thread.sleep(5);
            System.out.println("       40 000 films, passage " + (turn + 1) + " : " + (System.nanoTime() - t) / 1_000_000 + " ms");
            for (Channel c : big) c.year = 0;
            android.net.ConnectivityManager.metered = true;
        }
        System.out.println(bad == 0 ? "classement : tests OK" : bad + " echecs");
        System.exit(bad == 0 ? 0 : 1);
    }
}
