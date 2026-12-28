package fr.moniptv.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** Small HTTP helper which also follows redirects between http and https. */
public final class Http {
    public static final String USER_AGENT = "MonIPTV/1.0 (Android)";

    /** For open services such as Wikipedia, which ask programs to say where they come from. */
    public static final String CONTACT_AGENT = "MonIPTV/1.0 (https://github.com/woam-wooaam/IPTV-app)";

    public static final class StatusException extends IOException {
        public final int code;
        StatusException(int code) {
            super("Le serveur a répondu " + code);
            this.code = code;
        }
    }

    public final String userAgent, referrer;
    private final Auth auth;

    public Http(String userAgent, String referrer) { this(userAgent, referrer, null); }

    public Http(String userAgent, String referrer, Auth auth) {
        this.auth = auth;
        this.userAgent = userAgent == null || userAgent.isEmpty() ? USER_AGENT : userAgent;
        this.referrer = referrer;
    }

    /** offset &lt; 0: whole resource. length &lt; 0: until the end. */
    public HttpURLConnection open(String url, long offset, long length) throws IOException {
        URL u = new URL(url);
        for (int hop = 0; hop < 10; hop++) {
            HttpURLConnection c = (HttpURLConnection) u.openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(20000);
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("User-Agent", userAgent);
            if (referrer != null && !referrer.isEmpty()) c.setRequestProperty("Referer", referrer);
            String secret = auth == null ? null : auth.headerFor(u);
            if (secret != null) c.setRequestProperty("Authorization", secret);
            // Without this Android adds gzip and hides the content length.
            c.setRequestProperty("Accept-Encoding", "identity");
            if (offset >= 0) c.setRequestProperty("Range", "bytes=" + offset + "-" + (length > 0 ? String.valueOf(offset + length - 1) : ""));
            int code = c.getResponseCode();
            if (code >= 300 && code < 400 && code != 304) {
                String to = c.getHeaderField("Location");
                c.disconnect();
                if (to == null) throw new StatusException(code);
                u = new URL(u, to);
                if (!u.getProtocol().equals("http") && !u.getProtocol().equals("https")) throw new IOException("Redirection non prise en charge");
                continue;
            }
            if (code >= 400) {
                c.disconnect();
                throw new StatusException(code);
            }
            return c;
        }
        throw new IOException("Trop de redirections");
    }

    /** Playlists often hold addresses with spaces or accents, which servers refuse as they are. */
    public static String clean(String url) {
        url = url.trim();
        if (url.startsWith("//")) url = "https:" + url;
        StringBuilder b = new StringBuilder(url.length() + 16);
        for (byte x : url.getBytes(StandardCharsets.UTF_8)) {
            int c = x & 255;
            if (c <= 32 || c > 126 || "\"<>\\^`{|}".indexOf(c) >= 0) b.append(String.format(Locale.ROOT, "%%%02X", c));
            else b.append((char) c);
        }
        return b.toString();
    }

    public static byte[] readAll(InputStream in, int max) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) {
            b.write(buf, 0, n);
            if (b.size() > max) throw new IOException("Réponse trop volumineuse");
        }
        return b.toByteArray();
    }
}
