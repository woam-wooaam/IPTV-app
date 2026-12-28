import com.sun.net.httpserver.*;
import fr.moniptv.core.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
public class AuthTest {
  static int bad;
  static void eq(Object got, Object want) { if (!Objects.equals(got, want)) { bad++; System.out.println("ECHEC attendu=" + want + " obtenu=" + got); } }
  static String get(Access a) { try { HttpURLConnection c = new Http(null, null, a.auth).open(a.url, -1, -1); return new String(Http.readAll(c.getInputStream(), 100000), StandardCharsets.UTF_8); } catch (IOException e) { return e.getMessage(); } }
  static void send(HttpExchange x, int code, String s) throws IOException { byte[] b = s.getBytes(StandardCharsets.UTF_8); x.sendResponseHeaders(code, b.length == 0 ? -1 : b.length); x.getResponseBody().write(b); x.close(); }
  public static void main(String[] z) throws Exception {
    String want = "Basic " + Base64.getEncoder().encodeToString("élo:p@ss:1&é".getBytes(StandardCharsets.UTF_8));
    HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0); int port = s.getAddress().getPort();
    s.createContext("/list.m3u", x -> send(x, want.equals(x.getRequestHeaders().getFirst("Authorization")) ? 200 : 401, "ok"));
    s.createContext("/same", x -> { x.getResponseHeaders().set("Location", "/list.m3u"); send(x, 302, ""); });
    s.createContext("/other", x -> { x.getResponseHeaders().set("Location", "http://localhost:" + port + "/echo"); send(x, 302, ""); });
    s.createContext("/echo", x -> send(x, 200, "auth=" + x.getRequestHeaders().getFirst("Authorization")));
    s.createContext("/get.php", x -> send(x, 200, URLDecoder.decode(x.getRequestURI().getRawQuery(), "UTF-8")));
    s.start(); String b = "http://127.0.0.1:" + port;
    eq(get(Access.of(b + "/list.m3u", "élo", "p@ss:1&é")), "ok");
    eq(get(Access.of(b + "/list.m3u", "élo", "faux")), "Le serveur a répondu 401");
    eq(get(Access.of(b + "/list.m3u", "", "")), "Le serveur a répondu 401");
    eq(get(Access.of(b + "/same", "élo", "p@ss:1&é")), "ok");
    eq(get(Access.of(b + "/other", "élo", "x")), "auth=null");
    eq(get(Access.of("http://%C3%A9lo:p%40ss%3A1%26%C3%A9@127.0.0.1:" + port + "/list.m3u", "", "")), "ok");
    eq(get(Access.of(b, "u&1", "p é")), "username=u&1&password=p é&type=m3u_plus&output=ts");
    eq(Access.of("http://h:8080/", "u", "p").url, "http://h:8080/get.php?username=u&password=p&type=m3u_plus&output=ts");
    eq(Access.of("http://h/x/get.php?username=a&password=b&type=m3u&output=m3u8", "u", "p").url, "http://h/x/get.php?username=u&password=p&type=m3u&output=m3u8");
    eq(Access.of("http://h/get.php?username=a&password=b", "", "").url, "http://h/get.php?username=a&password=b");
    eq(Access.of("https://h/l.m3u", "u", "p").auth.headerFor(new URL("http://h/l.m3u")), null);
    eq(Access.normalize(" serveur.com:8080 "), "http://serveur.com:8080");
    for (String k : new String[] {"", "rtmp://a/b", "a b"}) try { Access.normalize(k); eq("accepte " + k, null); } catch (MalformedURLException e) { }
    Channel c = new M3uParser().parse(new ByteArrayInputStream("#EXTM3U\n#EXTINF:-1,A\nhttp://u:p@h/1.ts\n#EXTINF:-1,B\nhttp://h/a@b.ts\n".getBytes())).get(0);
    eq(c.url, "http://h/1.ts"); eq(c.auth.headerFor(new URL("http://h/1.ts")), "Basic dTpw");
    // recording a protected direct stream
    s.createContext("/live.ts", x -> { if (x.getRequestHeaders().getFirst("Authorization") == null) { send(x, 401, "no"); return; } byte[] d = new byte[1880]; for (int i = 0; i < d.length; i += 188) d[i] = 0x47; x.sendResponseHeaders(200, d.length); x.getResponseBody().write(d); x.close(); });
    StreamRecorder r = new StreamRecorder(b + "/live.ts", null, null, Auth.of(new URL(b), "u", "p"), new File(z[0]), 0); r.run(); eq(r.error(), null); eq(r.bytes(), 1880L);
    s.stop(0); System.out.println(bad == 0 ? "identifiants : tests OK" : bad + " echecs");
  }
}
