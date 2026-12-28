package fr.moniptv.core;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** Finds a logo for a channel in the public domain iptv-org database (channels.csv and logos.csv). */
public final class LogoIndex {
    private static final Pattern BRACKETS = Pattern.compile("\\([^)]*\\)|\\[[^\\]]*\\]");
    private static final Pattern PREFIX = Pattern.compile("^\\W*[a-z]{2,3}\\s*[|:\\])┃▎]+\\s*|^[a-z]{2} +[-–] +");
    private static final Pattern QUALITY = Pattern.compile("\\b(u?f?hd|sd|[48]k|hevc|h\\.?26[45]|x26[45]|\\d{3,4}[pi]|\\d{2}\\s?fps|raw|vip|backup|hq|lq)\\b");

    private static final class Logo { String url; int score; }

    private final Map<String, Logo> byId = new HashMap<>();
    private final Map<String, List<String>> byName = new HashMap<>();
    private final Map<String, String> countryOf = new HashMap<>();

    public LogoIndex(InputStream channels, InputStream logos) throws IOException {
        List<String> f = new ArrayList<>();
        BufferedReader r = new BufferedReader(new InputStreamReader(logos, StandardCharsets.UTF_8), 1 << 16);
        Map<String, Integer> c = header(r);
        while (row(r, f)) {
            String format = at(f, c, "format"), url = at(f, c, "url");
            // Android cannot draw SVG, and only recent versions read AVIF.
            if (!url.startsWith("http") || format.equals("SVG") || format.equals("AVIF")) continue;
            int s = (at(f, c, "in_use").equals("TRUE") ? 4 : 0) + (at(f, c, "feed").isEmpty() ? 2 : 0) + (format.equals("PNG") ? 1 : 0);
            String id = at(f, c, "channel").toLowerCase(Locale.ROOT);
            Logo old = byId.get(id);
            if (old != null && old.score >= s) continue;
            Logo l = new Logo();
            l.url = url;
            l.score = s;
            byId.put(id, l);
        }
        r = new BufferedReader(new InputStreamReader(channels, StandardCharsets.UTF_8), 1 << 16);
        c = header(r);
        while (row(r, f)) {
            String id = at(f, c, "id").toLowerCase(Locale.ROOT);
            String country = at(f, c, "country");
            countryOf.put(id, country.equals("UK") ? "GB" : country);
            name(at(f, c, "name"), id);
            for (String alt : at(f, c, "alt_names").split(";")) name(alt, id);
        }
        if (byId.isEmpty() || byName.isEmpty()) throw new IOException("Base de logos illisible");
    }

    private void name(String n, String id) {
        String k = key(n);
        if (k.isEmpty()) return;
        List<String> l = byName.get(k);
        if (l == null) byName.put(k, l = new ArrayList<>(1));
        if (!l.contains(id)) l.add(id);
    }

    /** Null when nothing matches with confidence. */
    public String find(Channel c) {
        if (c.tvgId != null) {
            int at = c.tvgId.indexOf('@');
            Logo l = byId.get((at > 0 ? c.tvgId.substring(0, at) : c.tvgId).toLowerCase(Locale.ROOT));
            if (l != null) return l.url;
        }
        if (c.type != Channel.LIVE) return null;
        List<String> ids = byName.get(key(c.name));
        if (ids == null) return null;
        String found = null;
        for (String id : ids) {
            if (!byId.containsKey(id) || c.countries.length > 0 && !c.inCountry(countryOf.get(id))) continue;
            if (found != null) return c.countries.length > 0 ? byId.get(found).url : null; // same name in several countries
            found = id;
        }
        return found == null ? null : byId.get(found).url;
    }

    /** Country of a live channel known by its name in one country only, or null. */
    public String country(Channel c) {
        if (c.type != Channel.LIVE) return null;
        String k = key(c.name);
        List<String> ids = k.length() < 3 ? null : byName.get(k);
        if (ids == null) return null;
        String found = null;
        for (String id : ids) {
            String n = countryOf.get(id);
            if (n == null || n.isEmpty() || found != null && !found.equals(n)) return null;
            found = n;
        }
        return found;
    }

    /** "|FR| TF1 FHD [backup]" and "TF1" give the same key. */
    static String key(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); ) {
            int p = s.codePointAt(i);
            i += Character.charCount(p);
            if (Character.getType(p) != Character.OTHER_SYMBOL) b.appendCodePoint(p);
        }
        String n = Text.fold(Normalizer.normalize(b, Normalizer.Form.NFKC));
        n = BRACKETS.matcher(n).replaceAll(" ");
        n = PREFIX.matcher(n).replaceFirst("");
        n = QUALITY.matcher(n).replaceAll(" ");
        b.setLength(0);
        for (int i = 0; i < n.length(); i++) {
            char ch = n.charAt(i);
            if (ch == '+') b.append("plus");
            else if (ch == '&') b.append("and");
            else if (Character.isLetterOrDigit(ch)) b.append(ch);
        }
        return b.toString();
    }

    // ---- CSV ----

    private static Map<String, Integer> header(BufferedReader r) throws IOException {
        List<String> f = new ArrayList<>();
        Map<String, Integer> m = new HashMap<>();
        if (row(r, f)) for (int i = 0; i < f.size(); i++) m.put(f.get(i).replace("\uFEFF", ""), i);
        return m;
    }

    private static String at(List<String> f, Map<String, Integer> c, String name) {
        Integer i = c.get(name);
        return i == null || i >= f.size() ? "" : f.get(i);
    }

    private static boolean row(BufferedReader r, List<String> out) throws IOException {
        out.clear();
        String l = r.readLine();
        if (l == null) return false;
        StringBuilder b = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; ; i++) {
            if (i >= l.length()) {
                if (!quoted) break;
                String more = r.readLine();
                if (more == null) break;
                b.append('\n');
                l = more;
                i = -1;
                continue;
            }
            char ch = l.charAt(i);
            if (quoted) {
                if (ch != '"') b.append(ch);
                else if (i + 1 < l.length() && l.charAt(i + 1) == '"') { b.append('"'); i++; }
                else quoted = false;
            } else if (ch == '"') quoted = true;
            else if (ch == ',') { out.add(b.toString()); b.setLength(0); }
            else b.append(ch);
        }
        out.add(b.toString());
        return true;
    }
}
