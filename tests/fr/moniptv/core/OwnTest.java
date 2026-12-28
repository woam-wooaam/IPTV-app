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
        check("noms retenus", f.follow(all, "A") && !f.follow(all, "A"));
        f = new Favorites(f.json(), Collections.<String>emptySet());
        check("ajout", f.toggle(film, "A") && f.has(film) && !f.has(other));
        check("après redémarrage", new Favorites(f.json(), old).has(film));
        List<Channel> moved = Arrays.asList(ch("TF1", "http://h/1?t=2", 0), ch("Heat (1995)", "http://h/9?t=2", 0), ch("Heat (1995)", "http://h/2?t=2", 1));
        check("une autre liste ne prend pas les favoris", !f.follow(moved, "B") && f.has(tf1));
        check("adresses changées", f.follow(moved, "A") && f.has(moved.get(0)) && f.has(moved.get(2)) && !f.has(moved.get(1)) && f.urls().size() == 3);
        check("absent pour un temps : gardé", !f.follow(Arrays.asList(e1), "A") && f.urls().size() == 3);
        f = new Favorites(null, Collections.<String>emptySet());
        check("épisode : toute la série", f.toggle(e2, "A") && f.has(dark) && f.has(e1) && f.urls().equals(Collections.singleton("series:dark")));
        check("retrait par un autre épisode", !f.toggle(e1, "A") && !f.has(dark) && f.urls().isEmpty());
        f = new Favorites(null, new HashSet<>(Arrays.asList("http://h/4")));
        check("ancien épisode favori retiré", !f.toggle(e2, "A") && f.urls().isEmpty());
        f = new Favorites(null, new HashSet<>(Arrays.asList("http://h/u/p/7")));
        f.replace("/u/p/", "/v/q/");
        check("identifiant changé", f.urls().contains("http://h/v/q/7"));
        check("favoris abîmés", new Favorites("[{", old).urls().size() == 2);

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
        System.out.println(bad == 0 ? "favoris et déjà enregistrés : tests OK" : bad + " echecs");
    }
}
