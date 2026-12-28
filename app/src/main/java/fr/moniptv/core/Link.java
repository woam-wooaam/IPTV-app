package fr.moniptv.core;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Words exchanged by a phone and a TV on the home network: one line of JSON each way, then the bytes
 * of the file. A web page cannot speak it, so a browser cannot be used to reach the TV.
 */
final class Link {
    static final int PORT = 8091, SEARCH_PORT = 8092;
    static final String SEARCH = "MONIPTV?1";

    private Link() {}

    static void write(OutputStream out, JSONObject o) throws IOException {
        out.write((o.toString() + "\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    /** Reads byte by byte: what follows the line belongs to the file. */
    static JSONObject read(InputStream in) throws IOException {
        byte[] b = new byte[16384];
        int n = 0, c;
        while ((c = in.read()) != '\n') {
            if (c < 0) throw new IOException("Connexion coupée");
            if (n == b.length || n == 0 && c != '{') throw new IOException("Demande inconnue");
            b[n++] = (byte) c;
        }
        try { return new JSONObject(new String(b, 0, n, StandardCharsets.UTF_8)); } catch (JSONException e) { throw new IOException("Demande inconnue"); }
    }

    static JSONObject message(Object... pairs) {
        JSONObject o = new JSONObject();
        try { for (int i = 0; i < pairs.length; i += 2) o.put((String) pairs[i], pairs[i + 1]); } catch (JSONException e) { throw new IllegalArgumentException(e); }
        return o;
    }
}
