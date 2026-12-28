package fr.moniptv.core;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** Reads M3U / M3U Plus playlists. */
public final class M3uParser {
    private static final Pattern EPISODE = Pattern.compile("(?i)\\bS\\d{1,2}\\s?[.x-]?\\s?E\\d{1,3}\\b");
    private static final String[] WEB_PAGES = {"youtube.com/", "youtu.be/", "dailymotion.com/", "twitch.tv/", "facebook.com/"};

    private final Countries countries = new Countries();
    private final Map<String, String[]> groupCache = new HashMap<>();
    private final Map<String, Boolean> vodCache = new HashMap<>();

    public List<Channel> parse(InputStream in) throws IOException {
        BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8), 1 << 16);
        List<Channel> out = new ArrayList<>();
        Map<String, String> attrs = new HashMap<>();
        String title = null, extGroup = null, ua = null, ref = null, line;
        boolean sawHeader = false;
        String under = "";
        while ((line = r.readLine()) != null) {
            line = line.trim();
            if (!line.isEmpty() && line.charAt(0) == '\uFEFF') line = line.substring(1).trim();
            if (line.isEmpty()) continue;
            if (line.charAt(0) == '#') {
                if (line.startsWith("#EXTM3U")) {
                    sawHeader = true;
                } else if (line.startsWith("#EXTINF:")) {
                    sawHeader = true;
                    attrs.clear();
                    title = extinf(line, attrs);
                } else if (line.startsWith("#EXTGRP:")) {
                    extGroup = line.substring(8).trim();
                } else if (line.startsWith("#EXTVLCOPT:")) {
                    String o = line.substring(11).trim();
                    int eq = o.indexOf('=');
                    if (eq > 0) {
                        String k = o.substring(0, eq).trim().toLowerCase(Locale.ROOT), v = o.substring(eq + 1).trim();
                        if (k.equals("http-user-agent")) ua = v;
                        else if (k.equals("http-referrer") || k.equals("http-referer")) ref = v;
                    }
                } else if (line.startsWith("#EXT-X-TARGETDURATION") || line.startsWith("#EXT-X-STREAM-INF")) {
                    throw new IOException("Ce lien est une vidéo, pas une liste de chaînes.");
                }
                continue;
            }
            if (!sawHeader && out.isEmpty() && (line.startsWith("<") || line.startsWith("{")))
                throw new IOException("Ce lien ne renvoie pas une liste M3U.");
            if (line.contains("://")) {
                String header = title == null ? null : header(title);
                if (header != null) {
                    under = countries.category(header); // "##### FRANCE #####" announces the channels that follow
                } else {
                    Channel c = build(line, title, attrs, extGroup, ua, ref);
                    if (c != null) {
                        if (c.countries.length == 0 && !under.isEmpty()) c.countries = countries.one(under);
                        out.add(c);
                    }
                }
            }
            title = null; extGroup = null; ua = null; ref = null;
            attrs.clear();
        }
        spread(out);
        return out;
    }

    /** Text of a decorative line such as "=== SPORT ===", or null for a real channel. */
    static String header(String t) {
        int a = 0, b = t.length();
        while (a < b && !Character.isLetterOrDigit(t.charAt(a)) && t.charAt(a) != '|' && t.charAt(a) != '[' && t.charAt(a) != '(') a++;
        while (b > a && !Character.isLetterOrDigit(t.charAt(b - 1)) && t.charAt(b - 1) != '|' && t.charAt(b - 1) != ']' && t.charAt(b - 1) != ')') b--;
        String left = t.substring(0, a).replace(" ", ""), right = t.substring(b).replace(" ", "");
        return left.length() >= 2 && right.length() >= 2 && left.charAt(0) == right.charAt(right.length() - 1) && left.charAt(0) < 0xD800 ? t.substring(a, b).trim() : null;
    }

    /** When nearly every entry of a category is from one country, the unlabelled ones are too. */
    private void spread(List<Channel> all) {
        Map<String[], Map<String, Integer>> seen = new java.util.IdentityHashMap<>();
        for (Channel c : all) {
            if (c.groups.length == 0) continue;
            Map<String, Integer> m = seen.get(c.groups);
            if (m == null) seen.put(c.groups, m = new HashMap<>());
            String k = c.countries.length == 0 ? "" : c.countries[0];
            Integer n = m.get(k);
            m.put(k, n == null ? 1 : n + 1);
        }
        Map<String[], String> main = new java.util.IdentityHashMap<>();
        for (Map.Entry<String[], Map<String, Integer>> e : seen.entrySet()) {
            int known = 0, best = 0, none = 0;
            String top = "";
            for (Map.Entry<String, Integer> k : e.getValue().entrySet()) {
                if (k.getKey().isEmpty()) { none = k.getValue(); continue; }
                known += k.getValue();
                if (k.getValue() > best) { best = k.getValue(); top = k.getKey(); }
            }
            if (none > 0 && known >= 5 && known >= none && best * 10 >= known * 9) main.put(e.getKey(), top);
        }
        if (main.isEmpty()) return;
        for (Channel c : all) if (c.countries.length == 0 && main.containsKey(c.groups)) c.countries = countries.one(main.get(c.groups));
    }

    private Channel build(String url, String title, Map<String, String> a, String extGroup, String ua, String ref) {
        for (String w : WEB_PAGES) if (url.contains(w)) return null;
        Channel c = new Channel();
        // Kodi style options: http://host/stream|User-Agent=x&Referer=y
        int bar = url.indexOf('|');
        if (bar > 0) {
            for (String kv : url.substring(bar + 1).split("&")) {
                int eq = kv.indexOf('=');
                if (eq < 1) continue;
                String k = kv.substring(0, eq).toLowerCase(Locale.ROOT), v = kv.substring(eq + 1);
                if (k.equals("user-agent")) ua = v;
                else if (k.equals("referer") || k.equals("referrer")) ref = v;
            }
            url = url.substring(0, bar);
        }
        int host = url.indexOf("://") + 3, slash = url.indexOf('/', host), at = url.indexOf('@', host);
        if (at > 0 && (slash < 0 || at < slash)) { // http://user:password@server/...
            try {
                Access x = Access.of(url, "", "");
                url = x.url;
                c.auth = x.auth;
            } catch (IOException e) { return null; }
        }
        c.url = url;
        String lower = url.toLowerCase(Locale.ROOT);
        if (!(lower.startsWith("http://") || lower.startsWith("https://"))) return null;
        String name = title;
        if (name == null || name.isEmpty()) name = a.get("tvg-name");
        if (name == null || name.isEmpty()) name = url.substring(url.lastIndexOf('/') + 1);
        c.name = name;
        if (a.get("tvg-logo") != null) c.logo = a.get("tvg-logo");
        c.tvgId = a.get("tvg-id");
        c.userAgent = first(ua, a.get("http-user-agent"), a.get("user-agent"));
        c.referrer = first(ref, a.get("http-referrer"), a.get("referrer"));
        String g = first(a.get("group-title"), extGroup, null);
        c.groups = groups(g);
        c.countries = countries.detect(a.get("tvg-country"), a.get("tvg-language"), a.get("tvg-id"), g, name);
        c.type = type(lower, name, vod(g));
        return c;
    }

    private static String first(String a, String b, String c) {
        if (a != null && !a.isEmpty()) return a;
        if (b != null && !b.isEmpty()) return b;
        return c != null && !c.isEmpty() ? c : null;
    }

    private String[] groups(String g) {
        if (g == null) return new String[0];
        String[] r = groupCache.get(g);
        if (r != null) return r;
        List<String> l = new ArrayList<>();
        for (String p : g.split(";")) {
            p = p.trim();
            if (!p.isEmpty() && !p.equalsIgnoreCase("undefined") && !l.contains(p)) l.add(p.intern());
        }
        r = l.toArray(new String[0]);
        groupCache.put(g, r);
        return r;
    }

    /** True for categories such as "VOD Italy". */
    private boolean vod(String group) {
        if (group == null) return false;
        Boolean b = vodCache.get(group);
        if (b == null) vodCache.put(group, b = Text.fold(group).matches(".*\\bvod\\b.*"));
        return b;
    }

    static int type(String url, String name, boolean vodGroup) {
        if (url.contains("/series/")) return Channel.SERIES;
        String path = url;
        int q = path.indexOf('?');
        if (q > 0) path = path.substring(0, q);
        boolean file = path.endsWith(".mp4") || path.endsWith(".mkv") || path.endsWith(".avi") || path.endsWith(".mov") || path.endsWith(".m4v");
        boolean vod = file || url.contains("/movie/") || vodGroup;
        if (!vod) return Channel.LIVE;
        return EPISODE.matcher(name).find() ? Channel.SERIES : Channel.MOVIE;
    }

    /** Fills the attributes and returns the title, which starts after the first comma outside quotes. */
    static String extinf(String l, Map<String, String> attrs) {
        int i = 8, n = l.length();
        while (true) {
            int comma = l.indexOf(',', i), eq = l.indexOf("=\"", i);
            if (eq < 0 || comma >= 0 && comma < eq) return comma < 0 ? "" : l.substring(comma + 1).trim();
            int k = eq;
            while (k > i && l.charAt(k - 1) != ' ' && l.charAt(k - 1) != '"') k--;
            int e = closingQuote(l, eq + 2);
            if (e < 0) {
                int c = l.lastIndexOf(',');
                return c > eq ? l.substring(c + 1).trim() : "";
            }
            attrs.put(l.substring(k, eq).toLowerCase(Locale.ROOT), l.substring(eq + 2, e).trim());
            i = Math.min(n, e + 1);
        }
    }

    /** Some providers put quotes inside a value; a real end is followed by a space, a comma or the end. */
    private static int closingQuote(String l, int from) {
        int e = l.indexOf('"', from);
        while (e >= 0 && e + 1 < l.length() && l.charAt(e + 1) != ' ' && l.charAt(e + 1) != ',') {
            int next = l.indexOf('"', e + 1);
            if (next < 0) break;
            e = next;
        }
        return e;
    }
}
