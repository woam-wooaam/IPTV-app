package fr.moniptv.core;

import java.net.URL;
import java.nio.charset.StandardCharsets;

/** HTTP Basic credentials, sent only to the server they were given for. */
public final class Auth {
    private final String host, header;
    private final boolean secure;

    private Auth(String host, boolean secure, String header) {
        this.host = host;
        this.secure = secure;
        this.header = header;
    }

    public static Auth of(URL server, String user, String password) {
        return new Auth(server.getHost(), server.getProtocol().equals("https"), "Basic " + base64((user + ":" + password).getBytes(StandardCharsets.UTF_8)));
    }

    public static Auth bearer(URL server, String token) { return new Auth(server.getHost(), server.getProtocol().equals("https"), "Bearer " + token); }

    /** Null when this address must not receive the password: another host, or https downgraded to http. */
    public String headerFor(URL u) {
        return host.equalsIgnoreCase(u.getHost()) && (!secure || u.getProtocol().equals("https")) ? header : null;
    }

    String save() { return (secure ? "s " : "- ") + host + " " + header; }

    /** Null for null or for something that save() did not write. */
    static Auth read(String s) {
        String[] p = s == null ? new String[0] : s.split(" ", 3);
        return p.length == 3 ? new Auth(p[1], p[0].equals("s"), p[2]) : null;
    }

    static String base64(byte[] b) {
        String a = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < b.length; i += 3) {
            int n = (b[i] & 255) << 16 | (i + 1 < b.length ? (b[i + 1] & 255) << 8 : 0) | (i + 2 < b.length ? b[i + 2] & 255 : 0);
            s.append(a.charAt(n >> 18)).append(a.charAt(n >> 12 & 63));
            s.append(i + 1 < b.length ? a.charAt(n >> 6 & 63) : '=').append(i + 2 < b.length ? a.charAt(n & 63) : '=');
        }
        return s.toString();
    }
}
