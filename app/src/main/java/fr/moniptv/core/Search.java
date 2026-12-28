package fr.moniptv.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** What the person typed: a title, part of one, with a mistake perhaps, or a description such as "comédie française 2010". */
public final class Search {
    private static final Set<String> EMPTY = new HashSet<>(Arrays.asList("de", "des", "du", "la", "le", "les", "un", "une", "en", "et", "d", "l", "avec", "the", "a", "au", "aux", "of"));

    /** Folded as Channel.searchKey(). */
    private final String text;
    private final List<String> words = new ArrayList<>(), rest = new ArrayList<>();
    private int from, to, genres, language = -1, type = -1;

    public Search(String typed) {
        text = Text.fold(typed.trim()).replaceAll("\\s+", " ");
        for (String w : French.words(text)) words.add(w);
        List<String> l = new ArrayList<>(words);
        for (int i = 0; i < l.size(); i++) {
            String w = l.get(i), next = i + 1 < l.size() ? l.get(i + 1) : "";
            if (w.matches("(19|20)\\d\\d") && from == 0) { from = to = Integer.parseInt(w); continue; }
            if (w.matches("annees?") && next.matches("(19|20)?\\d0")) { decade(next); i++; continue; }
            if (w.matches("\\d0s|(19|20)\\d0s")) { decade(w.substring(0, w.length() - 1)); continue; }
            if (w.matches("francais|francaise|francaises|vf|french")) { language = French.LIKELY; continue; }
            if (w.matches("vostfr|vost")) { language = French.SUBTITLED; continue; }
            if (w.matches("films?")) { type = Channel.MOVIE; continue; }
            if (w.matches("series?")) { type = Channel.SERIES; continue; }
            int two = next.isEmpty() ? 0 : Genres.of(w + " " + next) & ~(Genres.of(w) | Genres.of(next));
            if (two != 0) { genres |= Integer.highestOneBit(two); i++; continue; }
            int g = w.length() < 4 && !w.equals("sf") ? 0 : Genres.of(w);
            if (g != 0) { genres |= Integer.lowestOneBit(g); continue; }
            if (!EMPTY.contains(w)) rest.add(w);
        }
    }

    private void decade(String s) {
        int y = Integer.parseInt(s);
        from = s.length() == 4 ? y : y < 30 ? 2000 + y : 1900 + y;
        to = from + 9;
    }

    public boolean isEmpty() { return text.isEmpty(); }

    /** True when something else than a title was recognised. */
    boolean describes() { return from > 0 || genres != 0 || language >= 0 || type >= 0; }

    /** 0 when it does not fit; the higher the better. A title always comes before a description. */
    public int score(Channel c) {
        String k = c.searchKey();
        int fame = Math.min(90, c.fame);
        int at = k.indexOf(text);
        if (at >= 0) {
            boolean start = at == 0 || !Character.isLetterOrDigit(k.charAt(at - 1)), end = at + text.length() == k.length() || !Character.isLetterOrDigit(k.charAt(at + text.length()));
            return 1000 + (start ? 300 : 0) + (start && end ? 200 : 0) + (start && end && k.length() < text.length() + 8 ? 200 : 0) + fame;
        }
        if (text.length() < 3) return 0;
        if (words.size() > 1 && all(words, k)) return 800 + fame;
        // "chtis" for "Ch'tis", "lhomme" for "L'Homme".
        if (k.indexOf('\'') >= 0 && text.indexOf('\'') < 0 && all(words, joined(k))) return 780 + fame;
        if (!describes() || c.type == Channel.LIVE) return 0;
        if (type >= 0 && c.type != type || from > 0 && (c.year < from || c.year > to) || genres != 0 && (c.genres & genres) != genres) return 0;
        if (language == French.LIKELY && c.french < French.LIKELY || language == French.SUBTITLED && c.french != French.SUBTITLED) return 0;
        // "film" alone, or a year alone, is no description: the title counts.
        if (!rest.isEmpty() && !all(rest, k)) return 0;
        return 400 + (c.french >= French.LIKELY ? 100 : 0) + (language == French.LIKELY && c.made ? 200 : 0) + fame;
    }

    private static String joined(String key) { return key.replace("'", ""); }

    private static boolean all(List<String> words, String key) {
        for (String w : words) if (!begins(w, key)) return false;
        return true;
    }

    /** True when a word of the title begins like this. */
    private static boolean begins(String w, String key) {
        for (int i = key.indexOf(w); i >= 0; i = key.indexOf(w, i + 1)) if (i == 0 || !Character.isLetterOrDigit(key.charAt(i - 1))) return true;
        return false;
    }

    // ---- Mistakes ----

    /** Slower: for when score() finds next to nothing. Every word must be in the title, give or take a letter or two. */
    public int near(Channel c) {
        List<String> look = describes() ? rest : words;
        int total = 0, count = 0;
        String k = c.searchKey();
        for (String w : look) {
            if (EMPTY.contains(w)) continue;
            int d = nearest(w, k), e = d != 0 && k.indexOf('\'') >= 0 ? nearest(w, joined(k)) : -1;
            if (e >= 0 && (d < 0 || e < d)) d = e;
            if (d < 0) return 0;
            total += d;
            count++;
        }
        return count == 0 ? 0 : Math.max(1, 300 - total * 60) + Math.min(90, c.fame);
    }

    private static int nearest(String w, String key) {
        int allowed = w.length() < 4 ? 0 : w.length() < 8 ? 1 : 2, best = -1, mask = mask(w, 0, w.length());
        for (int i = 0, from = -1; i <= key.length(); i++) {
            boolean in = i < key.length() && Character.isLetterOrDigit(key.charAt(i));
            if (in && from < 0) from = i;
            if (in || from < 0) continue;
            int length = i - from;
            // Letters that are missing altogether tell most words apart without comparing them.
            if (Math.abs(length - w.length()) <= allowed && Integer.bitCount(mask & ~mask(key, from, i)) <= allowed) {
                int d = distance(w, key, from, length, allowed);
                if (d <= allowed && (best < 0 || d < best)) best = d;
            }
            from = -1;
        }
        return best;
    }

    private static int mask(String s, int from, int to) {
        int m = 0;
        for (int i = from; i < to; i++) m |= 1 << (s.charAt(i) & 31);
        return m;
    }

    /** Letters added, removed, replaced or swapped with their neighbour. */
    static int distance(String a, String s, int from, int length, int limit) {
        int[] before = new int[length + 1], last = new int[length + 1], now = new int[length + 1];
        for (int j = 0; j <= length; j++) last[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            now[0] = i;
            int low = i;
            for (int j = 1; j <= length; j++) {
                char x = a.charAt(i - 1), y = s.charAt(from + j - 1);
                int d = Math.min(Math.min(now[j - 1], last[j]) + 1, last[j - 1] + (x == y ? 0 : 1));
                if (i > 1 && j > 1 && x == s.charAt(from + j - 2) && a.charAt(i - 2) == y) d = Math.min(d, before[j - 2] + 1);
                now[j] = d;
                low = Math.min(low, d);
            }
            if (low > limit) return limit + 1;
            int[] t = before;
            before = last;
            last = now;
            now = t;
        }
        return last[length];
    }

    // ---- A whole list ----

    /** Best first; equals keep the order of the list. */
    public List<Channel> in(List<Channel> all) {
        List<Channel> found = new ArrayList<>();
        List<Integer> scores = new ArrayList<>();
        for (Channel c : all) { int s = score(c); if (s > 0) { found.add(c); scores.add(s); } }
        if (found.size() < 3 && text.length() >= 4) {
            Set<Channel> known = new HashSet<>(found);
            for (Channel c : all) { int s = known.contains(c) ? 0 : near(c); if (s > 0) { found.add(c); scores.add(s); } }
        }
        Integer[] order = new Integer[found.size()];
        for (int i = 0; i < order.length; i++) order[i] = i;
        Arrays.sort(order, (a, b) -> scores.get(b) - scores.get(a));
        List<Channel> out = new ArrayList<>(order.length);
        for (int i : order) out.add(found.get(i));
        return out;
    }
}
