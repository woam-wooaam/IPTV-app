package fr.moniptv.core;

import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.util.Locale;

/**
 * Turns what the person typed (address, user name, password) into a request.
 *
 * Server only, or a get.php address: Xtream style, the credentials go into the link.
 * A link to a playlist file: HTTP Basic authentication.
 */
public final class Access {
    public final String url;
    /** Null when the server does not need HTTP authentication. */
    public final Auth auth;

    private Access(String url, Auth auth) {
        this.url = url;
        this.auth = auth;
    }

    /** Adds the missing http:// and checks the address. */
    public static String normalize(String s) throws MalformedURLException {
        s = s.trim();
        if (!s.contains("://")) s = "http://" + s;
        URL u = new URL(s);
        if (u.getHost() == null || u.getHost().isEmpty() || s.contains(" ") || !(u.getProtocol().equals("http") || u.getProtocol().equals("https")))
            throw new MalformedURLException(s);
        return s;
    }

    public static Access of(String address, String user, String password) throws IOException {
        URL u = new URL(address);
        if (u.getUserInfo() != null) {
            String info = u.getUserInfo();
            address = withoutUserInfo(address);
            if (user.isEmpty()) {
                int c = info.indexOf(':');
                user = decode(c < 0 ? info : info.substring(0, c));
                password = c < 0 ? "" : decode(info.substring(c + 1));
                return new Access(address, Auth.of(u, user, password));
            }
            u = new URL(address);
        }
        if (user.isEmpty()) return new Access(address, null);
        String path = u.getPath().toLowerCase(Locale.ROOT), query = u.getQuery();
        boolean server = (path.isEmpty() || path.equals("/")) && query == null;
        boolean panel = path.endsWith("/get.php") || path.endsWith("/player_api.php");
        if (!server && !panel) return new Access(address, Auth.of(u, user, password));

        String folder = server ? "/" : u.getPath().substring(0, u.getPath().lastIndexOf('/') + 1);
        StringBuilder b = new StringBuilder(u.getProtocol()).append("://").append(u.getAuthority()).append(folder)
                .append("get.php?username=").append(encode(user)).append("&password=").append(encode(password));
        String type = "m3u_plus", output = "ts";
        if (query != null) for (String kv : query.split("&")) {
            if (kv.startsWith("type=") && kv.length() > 5) type = kv.substring(5);
            else if (kv.startsWith("output=") && kv.length() > 7) output = kv.substring(7);
        }
        return new Access(b.append("&type=").append(type).append("&output=").append(output).toString(), null);
    }

    static String withoutUserInfo(String url) {
        int start = url.indexOf("://") + 3, end = start;
        while (end < url.length() && "/?#".indexOf(url.charAt(end)) < 0) end++;
        int at = url.lastIndexOf('@', end - 1);
        return at < start ? url : url.substring(0, start) + url.substring(at + 1);
    }

    private static String encode(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); } catch (UnsupportedEncodingException e) { throw new IllegalStateException(e); }
    }

    private static String decode(String s) {
        try { return URLDecoder.decode(s.replace("+", "%2B"), "UTF-8"); } catch (UnsupportedEncodingException | IllegalArgumentException e) { return s; }
    }
}
