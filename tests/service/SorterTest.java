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
    static byte[] gz;

    static byte[] zip(String... lines) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        try (Writer w = new OutputStreamWriter(new java.util.zip.GZIPOutputStream(b), StandardCharsets.UTF_8)) { for (String l : lines) w.write(l + "\n"); }
        return b.toByteArray();
    }

    static String fact(String kind, String title, int year, String genres, String language, boolean french, int links) { return Facts.line(kind.equals("s"), Titles.key(title), year, Genres.of(genres), language, french, links, year * 10 + links); }

    static String look(String title, int year, boolean series) throws IOException {
        Facts.Want w = new Facts.Want(title, year, series);
        Facts.find(new ByteArrayInputStream(gz), Arrays.asList(w));
        return w.found == null ? "-" : w.found.year + " " + Genres.text(w.found.genres, 5) + " " + w.found.language + (w.found.titles == Catalog.FRENCH_TITLE ? " titre français" : "");
    }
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
        check("genres de Wikidata", kinds("film noir").equals("Policier") && kinds("telenovela").equals("Drame, Romance") && kinds("newsreel").equals("Documentaire") && kinds("soap opera").equals("Drame") && kinds("space opera").equals("Science-fiction") && kinds("opéra").equals("Musique et spectacle"));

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
            byte[] b = p.equals("/facts") ? gz : body.getBytes(StandardCharsets.UTF_8);
            x.sendResponseHeaders(status, b.length);
            x.getResponseBody().write(b);
            x.close();
        });
        s.start();
        String base = "http://127.0.0.1:" + s.getAddress().getPort();
        Sorter.facts = base + "/facts";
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

        gz = zip(fact("f", "The Shawshank Redemption", 1994, "drame, policier", "en", false, 90), fact("f", "Les Évadés", 1994, "drame, policier", "en", true, 90), fact("f", "Amélie", 2001, "comédie, romance", "fr", false, 80), "ligne abîmée", "f\tx\ty",
                fact("f", "Dune", 1984, "science-fiction, aventure", "en", false, 60), fact("f", "Dune", 2021, "science-fiction, drame", "en", false, 80), fact("f", "Le Cid", 1961, "histoire", "en", false, 3), fact("f", "Le Cid", 1910, "drame", "fr", false, 40),
                fact("f", "Casa", 1990, "horreur", "en", false, 50), fact("s", "Casa", 2016, "drame", "es", false, 5), fact("s", "Lost", 2004, "aventure", "en", false, 70), fact("f", "Zzz", 1950, "western", "fr", false, 1));
        check("année donnée : le bon film", look("Dune", 2021, false).equals("2021 Drame, Science-fiction en") && look("Dune", 1984, false).equals("1984 Aventure, Science-fiction en") && look("Dune", 1985, false).startsWith("1984") && look("Dune", 2000, false).equals("-"));
        check("sans année, deux films aussi connus : seulement ce qui est commun", look("Dune", 0, false).equals("0 Science-fiction en"));
        check("sans année, un film bien plus connu", look("Le Cid", 0, false).equals("1910 Drame fr"));
        check("titre français", look("Les Évadés", 0, false).equals("1994 Policier, Drame en titre français") && look("The Shawshank Redemption", 0, false).equals("1994 Policier, Drame en"));
        check("film et série de même nom", look("Casa", 0, true).equals("2016 Drame es") && look("Casa", 0, false).equals("1990 Horreur en"));
        check("série datée par sa dernière saison", look("Lost", 2010, true).startsWith("2004") && look("Lost", 1999, true).equals("-"));
        check("inconnu", look("Rien du tout", 0, false).equals("-"));

        Sorter.start(all, shows, "p", list, false);
        wait("classement fini", () -> amelie.year == 2001 && Sorter.status().isEmpty());
        check("films du fournisseur", heat.year == 1995 && Genres.text(heat.genres, 9).equals("Policier, Drame") && Genres.text(fun.genres, 9).equals("Comédie") && fun.year == 1999 && Genres.text(none.genres, 9).equals("Western") && none.year == 1950);
        check("séries du fournisseur", casa.year == 2016 && Genres.text(dark.genres, 9).equals("Drame, Science-fiction") && dark.year == 2017 && dark.french == French.YES && casa.french == French.UNKNOWN);
        check("deux qualités, même film", amelie2.year == 2001 && amelie2.genres == amelie.genres && amelie.french == French.LIKELY);
        check("titre anglais : langue inconnue", shaw.year == 1994 && shaw.french == French.UNKNOWN);
        check("seulement des listes entières, aucun titre envoyé : " + asked, asked.equals(Arrays.asList("/player_api.php get_vod_streams", "/player_api.php get_series", "/facts null")));
        asked.clear();
        Sorter.start(all, shows, "p", list, false);
        Thread.sleep(500);
        List<Channel> got = App.me.library.films;
        Channel both = got.get(got.size() - 1);
        check("deux lignes, un film", App.me.library.filed && got.size() == 5 && both.copies != null && both.copies.size() == 2 && both.year == 2001 && both.made && both.work == amelie.work && amelie.work > 0 && both.fame == 80 && amelie.version != null);
        Sorter.say(amelie, Catalog.SAID_NO);
        wait("dit sur une version", () -> amelie.french == French.OTHER && both.french == French.LIKELY);
        Sorter.say(amelie, Catalog.NOTHING);
        check("rien n'est redemandé", asked.isEmpty() && Sorter.status().isEmpty());
        Files.write(new File(App.me.files, "facts.gz").toPath(), new byte[50]);
        all.add(film("Les Évadés", m + "17.mkv", null));
        Files.write(list.toPath(), new byte[11]);
        Sorter.start(all, shows, "p", list, false);
        wait("catalogue abîmé : dit", () -> Sorter.status().contains("abîmé"));
        Sorter.start(all, shows, "p", list, false);
        wait("puis téléchargé de nouveau", () -> all.get(all.size() - 1).year == 1994 && Sorter.status().isEmpty());
        check("titre français : probable", all.get(all.size() - 1).french == French.LIKELY);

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

        status = 500;
        Sorter.start(all, shows, "p", list, true);
        wait("serveurs en panne : l'ancien catalogue sert encore", () -> Sorter.status().contains("injoignable") && heat.year == 1995);
        android.net.ConnectivityManager.metered = true;
        new File(App.me.files, "facts.gz").delete();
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
