package fr.moniptv.core;

import java.util.*;

/** Favourites, and recognising what is already recorded. */
public class OwnTest {
    static int bad;

    static void check(String what, boolean ok) { if (!ok) { bad++; System.out.println("ECHEC " + what); } }

    static Channel ch(String name, String url, int type) {
        Channel c = new Channel();
        c.name = name;
        c.url = url;
        c.type = type;
        return c;
    }

    static boolean same(Channel c, String recording) { return Arrays.asList(Shows.ids(recording)).contains(Shows.id(c)); }

    public static void main(String[] z) {
        // Favourites
        Set<String> old = new HashSet<>(Arrays.asList("http://h/1", "series:dark"));
        Channel tf1 = ch("TF1", "http://h/1", 0), film = ch("Heat (1995)", "http://h/2", 1), other = ch("Heat (1995)", "http://h/9", 0);
        Channel e1 = ch("FR| Dark S01E01", "http://h/3", 2), e2 = ch("Dark.S01E02.1080p", "http://h/4", 2);
        List<Channel> all = new ArrayList<>(Arrays.asList(tf1, film, other, e1, e2));
        Channel dark = Shows.group(all).get(0);
        Favorites f = new Favorites(null, old);
        check("anciens favoris repris", f.has(tf1) && f.has(dark) && f.has(e1) && !f.has(film));
        check("noms retenus", f.follow(all, "A", false) && !f.follow(all, "A", false));
        f = new Favorites(f.json(), Collections.<String>emptySet());
        check("ajout", f.toggle(film, "A") && f.has(film) && !f.has(other));
        check("après redémarrage", new Favorites(f.json(), old).has(film));
        List<Channel> moved = Arrays.asList(ch("TF1", "http://h/1?t=2", 0), ch("Heat (1995)", "http://h/9?t=2", 0), ch("Heat (1995)", "http://h/2?t=2", 1));
        check("une autre liste ne prend pas les favoris", !f.follow(moved, "B", false) && f.has(tf1));
        check("adresses changées", f.follow(moved, "A", false) && f.has(moved.get(0)) && f.has(moved.get(2)) && !f.has(moved.get(1)) && f.urls().size() == 3);
        check("absent pour un temps : gardé", !f.follow(Arrays.asList(e1), "A", false) && f.urls().size() == 3);
        f = new Favorites(null, Collections.<String>emptySet());
        check("épisode : toute la série", f.toggle(e2, "A") && f.has(dark) && f.has(e1) && f.urls().equals(Collections.singleton("series:dark")));
        check("retrait par un autre épisode", !f.toggle(e1, "A") && !f.has(dark) && f.urls().isEmpty());
        f = new Favorites(null, new HashSet<>(Arrays.asList("http://h/4")));
        check("ancien épisode favori retiré", !f.toggle(e2, "A") && f.urls().isEmpty());
        f = new Favorites(null, new HashSet<>(Arrays.asList("http://h/u/p/7")));
        f.replace("/u/p/", "/v/q/");
        check("identifiant changé", f.urls().contains("http://h/v/q/7"));
        check("favoris abîmés", new Favorites("[{", old).urls().size() == 2);

        // Places of films when the provider changes the addresses
        long m = 60_000;
        History h = new History(new java.io.File("/nonexistent/h.json"));
        h.playlist("A");
        Channel fr = ch("Heat (1995)", "http://h/fr", 1), ar = ch("Heat (1995)", "http://h/ar", 1), solo = ch("Ronin", "http://h/r", 1);
        fr.countries = new String[] {"FR"};
        ar.countries = new String[] {"XA"};
        h.update(ar, 5 * m, 100 * m, null);
        h.update(fr, 20 * m, 100 * m, null);
        h.update(solo, 30 * m, 100 * m, null);
        Channel fr2 = ch("Heat (1995)", "http://h/fr?t=9", 1), ar2 = ch("Heat (1995)", "http://h/ar?t=9", 1), solo2 = ch("Ronin", "http://h/r?t=9", 1);
        fr2.countries = fr.countries;
        ar2.countries = ar.countries;
        List<Channel> next = Arrays.asList(ar2, fr2, solo2);
        check("reprise : autre liste ignorée", !h.follow(next, "B", false) && h.get(fr.url) != null);
        check("reprise : chaque langue garde sa place", h.follow(next, "A", false) && h.get(fr2.url).position == 20 * m && h.get(ar2.url).position == 5 * m && h.get(solo2.url).position == 30 * m && h.get(fr.url) == null && h.list().size() == 3);
        check("reprise : rien à changer ensuite", !h.follow(next, "A", false));
        h = new History(new java.io.File("/nonexistent/h.json")); // kept before the language and the playlist were
        h.update(ch("Heat (1995)", "http://h/x", 1), 7 * m, 100 * m, null);
        h.update(ch("Ronin", "http://h/y", 1), 8 * m, 100 * m, null);
        check("ancienne reprise : seulement si le nom est unique", h.follow(next, "A", true) && h.get(solo2.url).position == 8 * m && h.get("http://h/x") != null && h.get(fr2.url) == null);

        // Already recorded
        check("même épisode", same(e1, "FR| Dark S01E01") && same(e1, "Dark S01E01 VOSTFR") && same(e2, "FR| Dark S01E02"));
        check("autre épisode ou autre série", !same(e1, "FR| Dark S01E02") && !same(e1, "Dark Matter S01E01") && !same(e1, "Dark"));
        check("même film", same(film, "Heat (1995)") && same(film, "FR - Heat (1995) [4K]") && same(film, "Heat 1995"));
        check("autre film", !same(film, "Heat (1986)") && !same(film, "Heat 2 (1995)"));
        check("direct jamais marqué", Shows.id(tf1) == null && Shows.id(dark) == null);
        List<Channel> named = Arrays.asList(ch("Kaamelott Pilote 1", "k1", 2), ch("Kaamelott Pilote 2", "k2", 2), ch("Dark saison 2", "k3", 2), ch("Dark saison 2 bonus", "k4", 2));
        Shows.group(named);
        check("épisodes sans numéro", same(named.get(0), "Kaamelott Pilote 1") && !same(named.get(1), "Kaamelott Pilote 1") && same(named.get(2), "Dark saison 2") && !same(named.get(3), "Dark saison 2"));
        check("1x02", same(ch("Dark 1x02", "x", 1), "Dark 1x02"));
        // Versions of the same episodes
        List<Channel> two = new ArrayList<>();
        for (int i = 1; i <= 3; i++) for (String p : new String[] {"AR", "FR"}) {
            Channel c = ch("Casa S01E0" + i, "http://h/series/u/p/" + p + i + ".mkv", 2);
            c.countries = new String[] {p};
            c.groups = new String[] {"SERIES " + p};
            two.add(c);
        }
        two.remove(4); // the third episode exists in French only
        Channel casa = Shows.group(two).get(0);
        check("versions nommées", Shows.versions(casa).equals(Arrays.asList("Argentine", "France")));
        Channel fr1 = casa.episodes.get(1), ar1 = casa.episodes.get(0);
        check("jumeaux", fr1.country().equals("FR") && fr1.twin && ar1.twin && !casa.episodes.get(4).twin);
        check("suite dans la même langue", Shows.like(casa.episodes, fr1).size() == 3 && Shows.like(casa.episodes, ar1).size() == 2 && Shows.like(casa.episodes, fr1).get(1).country().equals("FR"));
        check("enregistré : la bonne version", Owned.match(fr1, "s1", "Casa S01E01 [France]", "s1", "FR", "France") == Owned.YES && Owned.match(ar1, "s2", "Casa S01E01 [France]", "s1", "FR", "France") == Owned.NO);
        check("adresse changée", Owned.match(fr1, "s9", "Casa S01E01 [France]", "s1", "FR", "France") == Owned.YES);
        check("reçu d'un téléphone", Owned.match(fr1, "s1", "Casa S01E01 [France]", "", "", "") == Owned.YES && Owned.match(ar1, "s2", "Casa S01E01 [France]", "", "", "") == Owned.NO);
        check("ancien enregistrement : version inconnue", Owned.match(fr1, "s1", "Casa S01E01", "", "", "") == Owned.MAYBE && Owned.match(casa.episodes.get(4), "s1", "Casa S01E03", "", "", "") == Owned.YES);
        check("titre avec version reconnu", same(fr1, "Casa S01E01 [France]") && !same(fr1, "Casa S01E02 [France]"));
        Channel heat = ch("Heat (1995)", "u", 1), chaleur = ch("AR | Heat (1995)", "v", 1);
        heat.countries = new String[] {"FR"};
        chaleur.countries = new String[] {"XA"};
        check("films en deux langues", Owned.match(heat, "a", "Heat (1995)", "b", "XA", "") == Owned.NO && Owned.match(heat, "a", "Heat (1995)", "b", "FR", "") == Owned.YES && Owned.match(chaleur, "a", "FR | Heat (1995)", "", "", "") == Owned.NO);

        // One language: quality, then category, then a number. A season in another quality does not cut the series.
        List<Channel> q = Arrays.asList(ch("X S01E01 1080p", "1", 2), ch("X S01E01 4K", "2", 2), ch("X S01E02 1080p", "3", 2));
        Channel x = Shows.group(q).get(0);
        check("qualités", Shows.versions(x).equals(Arrays.asList("1080p", "4K")) && Shows.like(x.episodes, q.get(1)).equals(Arrays.asList(q.get(1), q.get(2))));
        q = Arrays.asList(ch("X S01E01", "1", 2), ch("X S01E01", "2", 2), ch("X S01E02", "3", 2), ch("X S01E02", "4", 2));
        x = Shows.group(q).get(0);
        check("sans aucun indice", Shows.versions(x).equals(Arrays.asList("version 1", "version 2")) && Shows.like(x.episodes, q.get(0)).equals(Arrays.asList(q.get(0), q.get(2))));
        q = Arrays.asList(ch("X S01E01", "1", 2), ch("X S01E01", "1", 2), ch("X S01E02", "3", 2));
        x = Shows.group(q).get(0);
        check("même adresse deux fois : une ligne", x.episodes.size() == 2 && Shows.versions(x).isEmpty() && q.get(0).version == null);
        Countries k = new Countries();
        check("AR arabe ou Argentine", k.detect("AR", null, null, "Séries arabes", "x")[0].equals("XA") && k.detect("AR", null, null, "NOVELAS", "مسلسل")[0].equals("XA") && k.detect("AR", null, null, "NOVELAS", "x")[0].equals("AR"));
        System.out.println(bad == 0 ? "favoris et déjà enregistrés : tests OK" : bad + " echecs");
    }
}
