package fr.moniptv.core;

import java.util.Calendar;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Finds the real title, year and episode in names such as "FR - Inception (2010) [4K]" or "Dark.S01E02.MULTi.1080p". */
public final class Titles {
    public String title = "", episodeTitle = "";
    /** 0 when unknown. */
    public int year, season, episode;

    private static final Pattern EPISODE = Pattern.compile("(?i)\\bS(?:aison\\s*)?(\\d{1,2})\\s?[.x_-]?\\s?(?:E|EP|[ÉE]pisode)\\s*(\\d{1,4})\\b|\\b(\\d{1,2})x(\\d{2,3})\\b|\\bsaison\\s*(\\d{1,2})\\b");
    private static final Pattern PREFIX = Pattern.compile("^\\s*(?:[|\\[(┃▎]\\s*(?:4K[ -]?)?[A-Z]{2,5}(?:[- ][A-Z0-9]{2,4})?\\s*[|\\])┃▎]\\s*[-:|]?|(?:4K[ -])?[A-Z]{2,3}(?:-[A-Z0-9]{2,3})?\\s*(?:[|:]|\\s[-–]\\s)|(?:VF|VOSTFR|VOST|MULTI|4K|UHD|FHD|HD)\\s*[|:–-])\\s*");
    private static final Pattern BRACKET_YEAR = Pattern.compile("[(\\[]\\s*((?:19|20)\\d{2})\\s*[)\\]]");
    private static final Pattern LAST_YEAR = Pattern.compile("^(.+?)[\\s–-]+((?:19|20)\\d{2})$");
    private static final Pattern BRACKETS = Pattern.compile("\\([^)]*\\)|\\[[^\\]]*\\]|\\|[^|]*\\|");
    /** Everything from the first of these words on describes the file, not the work. */
    private static final Pattern TAGS = Pattern.compile("(?:^|[\\s._-])(?:(?i:2160p|1080[pi]|720p|480p|4k|uhd|fhd|hdr(?:10\\+?)?|blu-?ray|bdrip|brrip|dvdrip|web-?dl|webrip|web-?hd|hdrip|hdlight|hdtv|x26[45]|h\\.?26[45]|hevc|av1|10bits?|truefrench|vostfr|vost|multi|dolby|atmos)|HD|VF|VFF|VFQ|VFI|VO|CAM|HDCAM|TS|FRENCH|SUB|SUBFRENCH|MULTI)(?=$|[\\s._-]).*$");

    private Titles() {}

    public static Titles parse(String name) {
        Titles t = new Titles();
        String s = name.trim();
        if (s.indexOf(' ') < 0 && s.indexOf('.') != s.lastIndexOf('.')) s = s.replace('.', ' '); // release style file name
        Matcher p = PREFIX.matcher(s);
        for (int i = 0; i < 2 && p.find() && p.end() < s.length(); i++) p = PREFIX.matcher(s = s.substring(p.end()));
        Matcher e = EPISODE.matcher(s);
        if (e.find() && e.start() > 0) {
            t.season = number(e.group(1), e.group(3), e.group(5));
            t.episode = number(e.group(2), e.group(4), null);
            t.episodeTitle = strip(BRACKETS.matcher(TAGS.matcher(s.substring(e.end())).replaceFirst("")).replaceAll(" "));
            s = s.substring(0, e.start());
        }
        Matcher y = BRACKET_YEAR.matcher(s);
        if (y.find()) {
            t.year = Integer.parseInt(y.group(1));
            if (strip(s.substring(0, y.start())).length() > 0) s = s.substring(0, y.start());
        }
        String bare = strip(BRACKETS.matcher(s).replaceAll(" "));
        if (bare.isEmpty()) bare = strip(s);
        String cut = strip(TAGS.matcher(bare).replaceFirst(""));
        if (!cut.isEmpty()) bare = cut;
        Matcher l = LAST_YEAR.matcher(bare);
        if (t.year == 0 && l.matches()) {
            int v = Integer.parseInt(l.group(2));
            if (v <= Calendar.getInstance().get(Calendar.YEAR) + 1) { // "Blade Runner 2049" keeps its number
                t.year = v;
                bare = strip(l.group(1));
            }
        }
        t.title = bare.isEmpty() ? name.trim() : bare;
        return t;
    }

    /** Fast search for "S01E02", "s1 e2", "S01.EP02": fills start, season and episode. */
    static boolean mark(String s, int[] out) {
        for (int i = 1, n = s.length(); i < n - 3; i++) {
            char c = s.charAt(i);
            if (c != 'S' && c != 's' || Character.isLetterOrDigit(s.charAt(i - 1))) continue;
            int p = i + 1, season = 0, episode = 0, digits = 0;
            while (p < n && digits < 2 && digit(s.charAt(p))) { season = season * 10 + s.charAt(p++) - '0'; digits++; }
            if (digits == 0) continue;
            for (int k = 0; k < 3 && p < n && " ._-".indexOf(s.charAt(p)) >= 0; k++) p++;
            if (p >= n || s.charAt(p) != 'E' && s.charAt(p) != 'e') continue;
            p++;
            if (p < n && (s.charAt(p) == 'P' || s.charAt(p) == 'p')) p++;
            if (p < n && s.charAt(p) == ' ') p++;
            digits = 0;
            while (p < n && digits < 4 && digit(s.charAt(p))) { episode = episode * 10 + s.charAt(p++) - '0'; digits++; }
            if (digits == 0 || p < n && Character.isLetterOrDigit(s.charAt(p))) continue;
            out[0] = i;
            out[1] = season;
            out[2] = episode;
            return true;
        }
        return false;
    }

    private static boolean digit(char c) { return c >= '0' && c <= '9'; }

    private static String strip(String s) { return s.replaceAll("\\s+", " ").replaceAll("^[\\s|:_–.-]+|[\\s|:_–-]+$", ""); }

    private static int number(String a, String b, String c) {
        String s = a != null ? a : b != null ? b : c;
        return s == null ? 0 : Integer.parseInt(s);
    }

    /** Letters and digits only, for comparing titles. */
    public static String key(String s) {
        String f = Text.fold(s).replace("&", " et ").replace("œ", "oe");
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < f.length(); i++) if (Character.isLetterOrDigit(f.charAt(i))) b.append(f.charAt(i));
        return b.toString();
    }

    /** How well a search result fits; below 50 it is another work. */
    public static int score(String title, int year, String found, String original, int foundYear) {
        String k = key(title), a = key(found), b = original == null ? "" : key(original);
        int s;
        if (k.isEmpty()) return 0;
        if (k.equals(a) || k.equals(b)) s = 80;
        else if (k.length() >= 5 && (a.startsWith(k) || b.startsWith(k) || a.length() >= 5 && k.startsWith(a) || b.length() >= 5 && k.startsWith(b))) s = 45;
        else return 0;
        if (year > 0 && foundYear > 0) {
            int d = Math.abs(year - foundYear);
            s += d == 0 ? 20 : d == 1 ? 10 : -40;
        }
        return s;
    }
}
