package fr.moniptv.core;

import com.sun.net.httpserver.HttpServer;
import java.io.File;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Copies of a film, search, shelves of the home screen, Wikipedia articles found by number. */
public class HomeTest {
    static int bad;
    static void check(String what, boolean ok) { if (!ok) { bad++; System.out.println("ECHEC " + what); } }

    static Channel ch(String name, String url, String group, String... countries) {
        Channel c = new Channel();
        c.type = Channel.MOVIE;
        c.name = name;
        c.url = url;
        c.groups = group == null ? new String[0] : new String[] {group};
        c.countries = countries;
        return c;
    }

    static List<Channel> group(Channel... l) {
        Catalog.Name[] n = new Catalog.Name[l.length];
        for (int i = 0; i < l.length; i++) { Titles t = Titles.parse(l[i].name); n[i] = new Catalog.Name(t.title, t.year); }
        return Films.group(Arrays.asList(l), n);
    }

    static Channel film(String name, int year, String genres, int french, int fame) {
        Channel c = ch(name, "u:" + name + year, null);
        c.year = (short) year;
        c.genres = Genres.of(genres);
        c.french = (byte) french;
        c.fame = (short) fame;
        return c;
    }

    static String names(List<Channel> l) { StringBuilder b = new StringBuilder(); for (Channel c : l) b.append(b.length() > 0 ? ", " : "").append(c.name); return b.toString(); }

    public static void main(String[] a) throws Exception {
        // Copies
        Channel h1 = ch("FR - Heat (1995) [4K]", "1", "NETFLIX", "FR"), h2 = ch("FR - Heat 1995 1080p", "2", "ACTION", "FR"), h3 = ch("Heat", "3", null, "XA"), solo = ch("Ronin (1998)", "4", null, "FR"), d1 = ch("Dune (1984)", "5", null), d2 = ch("Dune (2021)", "6", null), d3 = ch("Dune (2022) VOSTFR", "7", null), d0 = ch("Dune", "8", null), again = ch("Heat (1995)", "1", "TOUT", "FR");
        h2.logo = "affiche";
        List<Channel> l = group(h1, solo, h2, d1, h3, d2, d3, d0, again);
        check("regroupés : " + names(l), names(l).equals("Heat (1995), Ronin (1998), Dune (1984), Dune (2021), Dune"));
        Channel heat = l.get(0);
        check("trois lignes, celle en double retirée", heat.copies.size() == 3 && heat.logo.equals("affiche") && heat.inCountry("FR") && heat.inCountry("XA") && heat.groups.length == 2);
        check("versions nommées : " + Shows.versions(heat), Shows.versions(heat).equals(Arrays.asList("France · 4K", "France · 1080p", "Monde arabe")));
        List<Channel> plain = group(ch("Alien", "a1", null), ch("Alien [4K]", "a2", null));
        check("sans précision à côté de la 4K : " + Shows.versions(plain.get(0)), Shows.versions(plain.get(0)).equals(Arrays.asList("Normale", "4K")) && Films.best(plain.get(0), null).url.equals("a1"));
        check("film seul : la ligne elle-même", l.get(1) == solo && solo.film.equals("films:ronin-1998") && solo.version == null);
        h1.french = h2.french = French.YES;
        h3.french = French.OTHER;
        h3.year = 1995;
        h3.fame = 40;
        Films.sum(heat);
        check("ensemble", heat.french == French.YES && heat.year == 1995 && heat.fame == 40);
        check("copie choisie : français, sans 4K", Films.best(heat, null) == h2 && Films.best(heat, "Monde arabe") == h3 && Films.best(heat, "disparue") == h2 && Films.best(solo, null) == solo);
        check("regrouper deux fois donne pareil", names(group(h1, solo, h2, d1, h3, d2, d3, d0)).equals(names(l)) && heat.url.equals("films:heat-1995"));
        Favorites f = new Favorites(null, new HashSet<>(Arrays.asList("3")));
        check("ancien favori d'une ligne : tout le film", f.has(heat) && f.has(h3) && !f.has(solo));
        check("retiré partout", !f.toggle(heat, "A") && f.urls().isEmpty());
        f.toggle(h2, "A");
        check("favori par une ligne", f.has(heat) && f.has(h1) && f.urls().equals(Collections.singleton("films:heat-1995")));
        f = new Favorites(null, new HashSet<>(Arrays.asList("films:heat")));
        check("année apprise après", f.has(heat) && !f.toggle(heat, "A") && f.urls().isEmpty());
        check("description commune", Catalog.key(heat) != null && Catalog.key(heat).equals(Catalog.key(h1)));

        // Search
        List<Channel> all = new ArrayList<>(Arrays.asList(film("Bienvenue chez les Ch'tis", 2008, "comédie", 4, 30), film("Les Bronzés", 1978, "comédie", 4, 12), film("Le Dîner de cons", 1998, "comédie", 3, 25), film("The Hangover", 2009, "comédie", 1, 50), film("2012", 2009, "action", 4, 60),
                film("Avengers", 2012, "action, science-fiction", 4, 80), film("Astérix et Obélix : Mission Cléopâtre", 2002, "comédie, aventure", 4, 40), film("Terminator 2", 1991, "action, science-fiction", 2, 70), film("Inception", 2010, "science-fiction, thriller", 4, 90), film("Intouchables", 2011, "comédie, drame", 4, 60), film("Heat", 1995, "policier", 4, 50), film("Heathers", 1989, "comédie", 1, 20)));
        Channel tv = ch("Action", "tv", null);
        tv.type = Channel.LIVE;
        Channel serie = film("H", 1998, "comédie", 4, 9);
        serie.type = Channel.SERIES;
        serie.episodes = new ArrayList<>();
        all.add(tv);
        all.add(serie);
        String[][] q = {{"comédie française 2010", ""}, {"comedie française 2008", "Bienvenue chez les Ch'tis"}, {"comédie années 90 français", "Le Dîner de cons, H"}, {"films comédie années 90 vf", "Le Dîner de cons"}, {"série comédie", "H"}, {"2012", "2012, Avengers"}, {"action", "Action, Avengers, 2012, Terminator 2"}, {"bienvenue chtis", "Bienvenue chez les Ch'tis"},
                {"science fiction", "Inception, Avengers, Terminator 2"}, {"sf vostfr", "Terminator 2"}, {"heat", "Heat, Heathers"}, {"cleopatre asterix", "Astérix et Obélix : Mission Cléopâtre"}, {"mission cleopatre", "Astérix et Obélix : Mission Cléopâtre"}, {"intouchable", "Intouchables"}, {"intoucahbles", "Intouchables"}, {"inseption", "Inception"},
                {"bienvenu chez les chtis", "Bienvenue chez les Ch'tis"}, {"asterics cleopatre", "Astérix et Obélix : Mission Cléopâtre"}, {"terminateur", "Terminator 2"}, {"xyzxyz", ""}, {"diner cons", "Le Dîner de cons"}};
        for (String[] s : q) { String got = names(new Search(s[0]).in(all)); check("recherche « " + s[0] + " » : " + got, got.equals(s[1])); }
        check("distance", Search.distance("abcd", "xabdcx", 1, 4, 2) == 1 && Search.distance("abc", "abc", 0, 3, 1) == 0 && Search.distance("kitten", "sitting", 0, 7, 3) == 3);

        // Shelves
        List<Channel> films = new ArrayList<>(), shows = new ArrayList<>();
        String[] g = {"comédie", "action", "policier, thriller", "science-fiction, action", "horreur", "drame"};
        for (int i = 0; i < 1200; i++) films.add(film("Film " + i, 1960 + i % 67, g[i % 6], i % 4 == 0 ? French.OTHER : French.YES, i % 91));
        for (int i = 0; i < 300; i++) { Channel c = film("Serie " + i, 1990 + i % 37, g[i % 6], i % 3 == 0 ? French.UNKNOWN : French.LIKELY, i % 50); c.type = Channel.SERIES; shows.add(c); }
        Channel seen = films.get(3);
        List<Shelves.Shelf> s = Shelves.make(films, shows, Arrays.asList(seen), 2026, 5), same = Shelves.make(films, shows, Arrays.asList(seen), 2026, 5), next = Shelves.make(films, shows, Arrays.asList(seen), 2026, 6);
        Set<Channel> once = new HashSet<>();
        boolean twice = false, french = true, full = true, kinds = true;
        for (Shelves.Shelf x : s) {
            for (Channel c : x.items) { twice |= !once.add(c); french &= c.french >= French.LIKELY; kinds &= x.genre < 0 || (c.genres & 1 << x.genre) != 0; }
            full &= x.items.size() >= 6 && x.items.size() <= Shelves.SIZE;
        }
        check("rayons : aucun doublon, en français, bien rangés", !twice && french && full && kinds && !once.contains(seen) && s.size() > 10);
        check("d'après ce qui a été vu", s.get(0).title.equals("Parce que tu as regardé « Film 3 »") && (s.get(0).items.get(0).genres & seen.genres) != 0 && s.get(0).type == -1);
        check("récents d'abord", s.get(1).title.equals("Sorties 2026") && s.get(1).years.equals("2026") && s.get(1).items.get(0).year == 2026 && s.get(1).french);
        check("pareil toute la journée, différent demain", s.get(3).items.equals(same.get(3).items) && !s.get(3).items.equals(next.get(3).items));
        for (int i = 0; i < 400; i += 2) films.get(i * 3).made = true;
        List<Shelves.Shelf> ours = Shelves.make(films, shows, new ArrayList<>(), 2027, 5);
        boolean ok = false;
        for (Shelves.Shelf x : ours) if (x.title.equals("Comédies françaises")) { ok = x.made && x.genre == 3 && x.fame; for (Channel c : x.items) ok &= c.made && (c.genres & 8) != 0; }
        Channel vf = film("Le Voyage", 2027, "action", French.YES, 90), vo = film("The Journey", 2027, "action", French.LIKELY, 90);
        vf.work = vo.work = 77;
        List<Channel> twins = new ArrayList<>(films);
        twins.add(vo);
        twins.add(vf);
        int times = 0;
        for (int day = 0; day < 30; day++) for (Shelves.Shelf x : Shelves.make(twins, shows, new ArrayList<>(), 2026, day)) if (x.items.contains(vf)) { times++; if (x.items.contains(vo)) times = -1000; }
        check("deux titres du même film : une seule affiche", times > 0);
        check("comédies françaises, et l'année dernière quand la nouvelle est vide", ok && ours.get(0).title.equals("Sorties 2026"));
        // What was watched
        File hf = new File(a[0], "h.json");
        History h = new History(hf);
        h1.show = null;
        h.update(h1, 60_000, 6_000_000, null);
        check("un coup d'œil ne compte pas", h.seen().isEmpty() && h.of(heat).url.equals("1"));
        h.update(h1, 400_000, 6_000_000, null);
        h.update(solo, 6_000_000, 6_000_000, null);
        h.update(h2, 700_000, 6_000_000, null);
        h.save();
        h = new History(hf);
        check("vus, le dernier d'abord, gardés après la fin", h.seen().equals(Arrays.asList("films:heat-1995", "films:ronin-1998")) && h.get("4") == null && h.of(heat).url.equals("2") && h.list().size() == 2);
        check("sans rien savoir", Shelves.make(new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), 2026, 1).isEmpty());
        long t = System.nanoTime();
        List<Channel> big = new ArrayList<>();
        for (int i = 0; i < 40; i++) big.addAll(films);
        for (int i = 0; i < 3; i++) { t = System.nanoTime(); Shelves.make(big, shows, Arrays.asList(seen), 2026, i); }
        System.out.println("       rayons sur " + big.size() + " films : " + (System.nanoTime() - t) / 1_000_000 + " ms");
        t = System.nanoTime();
        new Search("intoucahbles").in(big);
        System.out.println("       recherche avec faute : " + (System.nanoTime() - t) / 1_000_000 + " ms");

        // Wikipedia by number
        List<String> asked = Collections.synchronizedList(new ArrayList<>());
        HttpServer srv = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        srv.createContext("/", x -> {
            String u = URLDecoder.decode(x.getRequestURI().toString(), "UTF-8"), r = "{}";
            asked.add(u);
            if (u.startsWith("/d") && u.contains("ids=Q42")) r = "{\"entities\":{\"Q42\":{\"sitelinks\":{\"frwiki\":{\"title\":\"Heat (film)\"},\"enwiki\":{\"title\":\"Heat (1995 film)\"}}}}}";
            else if (u.startsWith("/d") && u.contains("ids=Q43")) r = "{\"entities\":{\"Q43\":{\"sitelinks\":{\"enwiki\":{\"title\":\"Obscure\"}}}}}";
            else if (u.startsWith("/en") && u.contains("pageimages") && u.contains("Heat (1995 film)")) r = "{\"query\":{\"pages\":[{\"thumbnail\":{\"source\":\"http://w/heat.jpg\",\"width\":300,\"height\":450}}]}}";
            else if (u.startsWith("/en") && u.contains("pageimages")) r = "{\"query\":{\"pages\":[{\"thumbnail\":{\"source\":\"http://w/large.jpg\",\"width\":500,\"height\":300}}]}}";
            else if (u.startsWith("/en")) r = "{\"query\":{\"pages\":[{\"extract\":\"An obscure film.\"}]}}";
            else if (u.startsWith("/fr") && u.contains("extracts")) r = "{\"query\":{\"pages\":[{\"extract\":\"Heat est un film.\\n\\n== Synopsis ==\\nNeil McCauley est le chef d'une bande de braqueurs très organisée, que traque un inspecteur obstiné.\\n\\n== Fiche ==\\nx\"}]}}";
            byte[] b = r.getBytes(StandardCharsets.UTF_8);
            x.sendResponseHeaders(200, b.length);
            x.getResponseBody().write(b);
            x.close();
        });
        srv.start();
        String base = "http://127.0.0.1:" + srv.getAddress().getPort();
        Details.wikipedia = base + "/fr";
        Details.english = base + "/en";
        Details.wikidata = base + "/d";
        Details d = Details.find("Heat", 1995, false, "http://h/x.mkv", 42, "", new File(a[0]), true);
        check("fiche par numéro : " + d.summary, d.summary.startsWith("Neil McCauley") && d.poster.equals("http://w/heat.jpg") && d.source.equals("Wikipédia (CC BY-SA)") && !asked.toString().contains("search"));
        d = Details.find("Obscur", 0, false, "http://h/x.mkv", 43, "", new File(a[0]), true);
        check("anglais faute de mieux", d.summary.equals("An obscure film.") && d.poster.isEmpty() && d.notice.contains("anglais"));
        check("affiche seule", Details.poster(42).equals("http://w/heat.jpg") && Details.poster(43).isEmpty() && Details.poster(44).isEmpty());
        srv.stop(0);
        System.out.println(bad == 0 ? "accueil et recherche : tests OK" : bad + " echecs");
    }
}
