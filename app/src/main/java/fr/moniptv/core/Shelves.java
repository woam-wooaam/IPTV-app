package fr.moniptv.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Set;

/** The rows of the home screen, worked out from the playlist and from what was watched. Nothing leaves the device. */
public final class Shelves {
    public static final class Shelf {
        public final String title;
        public final List<Channel> items;
        /** What "see all" opens: Channel.MOVIE or SERIES, -1 for nothing; genre: number of Genres.NAMES or -1; years: "2026", "2010-" or empty;
         *  french: only these; made: only French productions; fame: best known first. */
        public int type = -1, genre = -1;
        public String years = "";
        public boolean french, made, fame;

        Shelf(String title, List<Channel> items) { this.title = title; this.items = items; }
    }

    public static final int SIZE = 14;
    private static final int LEAST = 6;
    /** Comedy, action, crime, thriller, science fiction, adventure, animation, family, horror, drama, romance, documentary, war, history. */
    private static final int[] ORDER = {3, 0, 4, 11, 9, 1, 2, 7, 10, 6, 12, 5, 13, 15};
    private static final String[] TITLES = {"Comédies", "Action", "Policiers", "Thrillers", "Science-fiction", "Aventure", "Animation", "En famille", "Horreur", "Drames", "Romance", "Documentaires", "Guerre", "Histoire"};

    private interface Worth { /** 0 or less: not for this shelf. */ double of(Channel c); }

    private final int day;
    private final Set<Channel> used = new HashSet<>();
    /** The same film may be listed under its French and its English title: it is shown once. */
    private final Set<Integer> works = new HashSet<>();
    private final List<Shelf> out = new ArrayList<>();

    private Shelves(int day) { this.day = day; }

    /** watched: films and series of the playlist, the last one first. day: the choice changes a little every day. */
    public static List<Shelf> make(List<Channel> films, List<Channel> shows, List<Channel> watched, int year, int day) {
        Shelves s = new Shelves(day);
        s.used.addAll(watched);
        for (Channel c : watched) s.works.add(c.work);
        s.works.remove(0);
        // Where French is known often enough, the rest would only be in the way.
        boolean filmsIn = french(films), showsIn = french(shows);
        List<Channel> all = new ArrayList<>(films);
        all.addAll(shows);
        int because = 0;
        for (Channel w : watched) {
            if (because == 2) break;
            if (Integer.bitCount(w.genres) == 0) continue;
            int before = s.out.size();
            s.add("Parce que tu as regardé « " + Titles.parse(w.name).title + " »", all, c -> c == w || !ok(c, filmsIn) ? 0 : likeness(w, c));
            if (s.out.size() > before) because++;
        }
        for (int y = year; y > year - 2; y--) { // in January the year has nothing yet
            int of = y, before = s.out.size();
            Shelf f = s.add("Sorties " + y, films, c -> c.year == of && ok(c, filmsIn) ? s.worth(c) : 0);
            f.type = Channel.MOVIE;
            f.years = String.valueOf(y);
            if (s.out.size() > before) break;
        }
        s.add("Séries récentes", shows, c -> !ok(c, showsIn) || c.year < year - 2 ? 0 : s.worth(c)).type = Channel.SERIES;
        Shelf comedy = s.add("Comédies françaises", films, c -> c.made && (c.genres & 1 << ORDER[0]) != 0 && c.french >= French.LIKELY ? s.worth(c) : 0);
        comedy.type = Channel.MOVIE;
        comedy.genre = ORDER[0];
        comedy.made = true;
        s.add("Films les plus connus", films, c -> ok(c, filmsIn) ? s.worth(c) : 0).type = Channel.MOVIE;
        Shelf french = s.add("Films français", films, c -> c.made && c.french >= French.LIKELY ? s.worth(c) : 0);
        french.type = Channel.MOVIE;
        french.made = true;
        s.add("Séries les plus connues", shows, c -> ok(c, showsIn) ? s.worth(c) : 0).type = Channel.SERIES;
        for (int i = 0; i < ORDER.length; i++) {
            int bit = 1 << ORDER[i];
            Shelf f = s.add(TITLES[i], films, c -> (c.genres & bit) == 0 || !ok(c, filmsIn) ? 0 : s.worth(c) / Math.max(1, Integer.bitCount(c.genres) - 1));
            f.type = Channel.MOVIE;
            f.genre = ORDER[i];
            if (i % 4 == 2) {
                Shelf t = s.add("Séries : " + TITLES[i].toLowerCase(java.util.Locale.FRENCH), shows, c -> (c.genres & bit) == 0 || !ok(c, showsIn) ? 0 : s.worth(c));
                t.type = Channel.SERIES;
                t.genre = ORDER[i];
            }
        }
        for (int d = 2000; d >= 1960; d -= 10) {
            int from = d;
            Shelf f = s.add("Films des années " + d, films, c -> c.year < from || c.year > from + 9 || !ok(c, filmsIn) ? 0 : s.worth(c));
            f.type = Channel.MOVIE;
            f.years = d + "-";
        }
        for (Shelf f : s.out) {
            f.fame = true;
            f.french = f.type == Channel.MOVIE ? filmsIn : f.type == Channel.SERIES && showsIn;
        }
        return s.out;
    }

    private static boolean french(List<Channel> l) {
        int n = 0;
        for (Channel c : l) if (c.french >= French.LIKELY && ++n >= 100) return true;
        return false;
    }

    private static boolean ok(Channel c, boolean french) { return french ? c.french >= French.LIKELY : c.french != French.OTHER; }

    /** Fame, with some chance that changes every day: otherwise the same posters would stay forever. */
    private double worth(Channel c) {
        int h = (c.url.hashCode() * 31 + day) * 0x9E3779B1;
        return (c.fame + 3) * (0.5 + (h >>> 16) / 65536.0);
    }

    /** Same kinds first, then a similar age, language and fame. */
    static double likeness(Channel a, Channel b) {
        int same = Integer.bitCount(a.genres & b.genres), any = Integer.bitCount(a.genres | b.genres);
        if (same == 0) return 0;
        double s = 60.0 * same / any + 6 * same;
        if (a.year > 0 && b.year > 0) s += Math.max(0, 15 - Math.abs(a.year - b.year));
        if (a.french == b.french) s += 5;
        if (a.type == b.type) s += 8;
        return s + Math.min(25, b.fame / 3.0);
    }

    private Shelf add(String title, List<Channel> from, Worth worth) {
        PriorityQueue<Object[]> best = new PriorityQueue<>(SIZE + 1, (a, b) -> Double.compare((Double) a[0], (Double) b[0]));
        for (Channel c : from) {
            if (used.contains(c) || c.work > 0 && works.contains(c.work)) continue;
            double w = worth.of(c);
            if (w <= 0 || best.size() == SIZE && w <= (Double) best.peek()[0]) continue;
            if (c.work > 0) {
                Object[] twin = null;
                for (Object[] o : best) if (((Channel) o[1]).work == c.work) twin = o;
                // The one whose language is surer stays.
                if (twin != null) { if (((Channel) twin[1]).french >= c.french) continue; best.remove(twin); }
            }
            best.add(new Object[] {w, c});
            if (best.size() > SIZE) best.poll();
        }
        List<Channel> l = new ArrayList<>();
        while (!best.isEmpty()) l.add((Channel) best.poll()[1]);
        Collections.reverse(l);
        Shelf s = new Shelf(title, l);
        if (l.size() < LEAST) return s; // too few: not shown, and its items may stand elsewhere
        used.addAll(l);
        for (Channel c : l) if (c.work > 0) works.add(c.work);
        out.add(s);
        return s;
    }
}
