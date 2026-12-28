package fr.moniptv.core;

import java.io.IOException;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Minimal HLS playlist reader, enough to record a stream. */
final class Hls {
    static final class Variant { String url, audioUrl; long bandwidth; int height; boolean hasVideo = true; }
    static final class Key { String url; byte[] iv; }
    static class Part { String url; long offset = -1, length = -1; }
    static final class Segment extends Part { long seq; double duration; boolean discontinuity, gap; Key key; Part map; }

    final List<Variant> variants = new ArrayList<>();
    final List<Segment> segments = new ArrayList<>();
    double targetDuration = 6;
    boolean ended;

    static Hls parse(String text, URL base) throws IOException {
        Hls h = new Hls();
        // For each sound group: the playlist of the preferred rendition, empty when that one is inside the video.
        Map<String, String> audio = new HashMap<>();
        Map<String, Integer> rank = new HashMap<>();
        String mine = java.util.Locale.getDefault().getLanguage();
        List<Map<String, String>> infs = new ArrayList<>();
        Map<String, String> inf = null;
        long seq = 0, rangeNext = 0;
        double dur = 0;
        boolean disc = false, gap = false;
        Key key = null;
        Part map = null;
        long[] range = null;
        String rangeUrl = null;
        for (String raw : text.split("\n")) {
            String l = raw.trim();
            if (l.isEmpty()) continue;
            if (l.startsWith("#")) {
                if (l.startsWith("#EXT-X-STREAM-INF:")) inf = attrs(l);
                else if (l.startsWith("#EXT-X-MEDIA:")) {
                    Map<String, String> a = attrs(l);
                    if ("AUDIO".equals(a.get("TYPE"))) {
                        String g = a.get("GROUP-ID"), lang = a.get("LANGUAGE"), about = a.get("CHARACTERISTICS");
                        int score = (lang != null && new java.util.Locale(lang.split("-")[0]).getLanguage().equals(mine) ? 4 : 0) + ("YES".equals(a.get("DEFAULT")) ? 2 : 0)
                                - (about != null && about.contains("describes-video") ? 8 : 0);
                        Integer old = rank.get(g);
                        if (old == null || score > old) {
                            rank.put(g, score);
                            audio.put(g, a.get("URI") == null ? "" : new URL(base, a.get("URI")).toString());
                        }
                    }
                } else if (l.startsWith("#EXT-X-TARGETDURATION:")) h.targetDuration = number(l);
                else if (l.startsWith("#EXT-X-MEDIA-SEQUENCE:")) seq = (long) number(l);
                else if (l.startsWith("#EXTINF:")) {
                    int c = l.indexOf(',');
                    dur = number(c > 0 ? l.substring(0, c) : l);
                } else if (l.startsWith("#EXT-X-BYTERANGE:")) range = range(l.substring(17));
                else if (l.equals("#EXT-X-DISCONTINUITY")) disc = true;
                else if (l.equals("#EXT-X-GAP")) gap = true;
                else if (l.equals("#EXT-X-ENDLIST")) h.ended = true;
                else if (l.startsWith("#EXT-X-KEY:")) {
                    Map<String, String> a = attrs(l);
                    String m = a.get("METHOD"), f = a.get("KEYFORMAT");
                    if (m == null || m.equals("NONE")) key = null;
                    else if (m.equals("AES-128") && (f == null || f.equals("identity")) && a.get("URI") != null) {
                        key = new Key();
                        key.url = new URL(base, a.get("URI")).toString();
                        key.iv = iv(a.get("IV"));
                    } else throw new StreamRecorder.UnsupportedStream("Contenu protégé (DRM) : enregistrement impossible.");
                } else if (l.startsWith("#EXT-X-MAP:")) {
                    Map<String, String> a = attrs(l);
                    if (a.get("URI") == null) continue;
                    map = new Part();
                    map.url = new URL(base, a.get("URI")).toString();
                    if (a.get("BYTERANGE") != null) {
                        long[] r = range(a.get("BYTERANGE"));
                        map.length = r[0];
                        map.offset = Math.max(0, r[1]);
                    }
                }
                continue;
            }
            String url = new URL(base, l).toString();
            if (inf != null) {
                Variant v = new Variant();
                v.url = url;
                try { v.bandwidth = Long.parseLong(String.valueOf(inf.get("BANDWIDTH"))); } catch (NumberFormatException ignored) { }
                String res = inf.get("RESOLUTION"), codecs = inf.get("CODECS");
                if (res != null && res.indexOf('x') > 0) {
                    try { v.height = Integer.parseInt(res.substring(res.indexOf('x') + 1).trim()); } catch (NumberFormatException ignored) { }
                } else if (codecs != null && !codecs.matches(".*(avc|hvc|hev|mp4v|vp0?9|av01|dvh).*")) v.hasVideo = false;
                h.variants.add(v);
                infs.add(inf);
                inf = null;
                continue;
            }
            Segment s = new Segment();
            s.url = url;
            s.seq = seq++;
            s.duration = dur;
            s.discontinuity = disc;
            s.gap = gap;
            s.key = key;
            s.map = map;
            if (range != null) {
                s.length = range[0];
                s.offset = range[1] >= 0 ? range[1] : url.equals(rangeUrl) ? rangeNext : 0;
                rangeNext = s.offset + s.length;
                rangeUrl = url;
            }
            range = null;
            disc = false;
            gap = false;
            h.segments.add(s);
        }
        for (int i = 0; i < infs.size(); i++) {
            String u = audio.get(infs.get(i).get("AUDIO"));
            h.variants.get(i).audioUrl = u == null || u.isEmpty() ? null : u;
        }
        return h;
    }

    /** Best picture up to this height; above it only when nothing smaller exists. */
    Variant best(int maxHeight) {
        Variant b = null;
        for (Variant v : variants) {
            if (b == null) { b = v; continue; }
            if (v.hasVideo != b.hasVideo) { if (v.hasVideo) b = v; continue; }
            boolean vBig = v.height > maxHeight, bBig = b.height > maxHeight;
            if (vBig != bBig ? bBig : vBig ? v.height < b.height || (v.height == b.height && v.bandwidth > b.bandwidth) : v.bandwidth > b.bandwidth) b = v;
        }
        return b;
    }

    private static double number(String l) {
        try { return Double.parseDouble(l.substring(l.indexOf(':') + 1).trim()); } catch (NumberFormatException e) { return 0; }
    }

    private static long[] range(String s) throws IOException {
        try {
            int at = s.indexOf('@');
            return new long[] {Long.parseLong((at < 0 ? s : s.substring(0, at)).trim()), at < 0 ? -1 : Long.parseLong(s.substring(at + 1).trim())};
        } catch (NumberFormatException e) { throw new IOException("Playlist HLS invalide"); }
    }

    private static byte[] iv(String s) {
        if (s == null || s.length() < 3) return null;
        String h = s.substring(2);
        byte[] b = new byte[16];
        for (int i = h.length(), o = 15; i > 0 && o >= 0; i -= 2, o--) b[o] = (byte) Integer.parseInt(h.substring(Math.max(0, i - 2), i), 16);
        return b;
    }

    static Map<String, String> attrs(String l) {
        Map<String, String> m = new HashMap<>();
        int i = l.indexOf(':') + 1, n = l.length();
        while (i < n) {
            int eq = l.indexOf('=', i);
            if (eq < 0) break;
            String k = l.substring(i, eq).trim(), v;
            if (eq + 1 < n && l.charAt(eq + 1) == '"') {
                int e = l.indexOf('"', eq + 2);
                if (e < 0) e = n;
                v = l.substring(eq + 2, e);
                i = l.indexOf(',', e);
            } else {
                int e = l.indexOf(',', eq);
                v = l.substring(eq + 1, e < 0 ? n : e).trim();
                i = e;
            }
            m.put(k, v);
            if (i < 0) break;
            i++;
        }
        return m;
    }
}
