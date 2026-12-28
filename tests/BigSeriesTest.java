import com.sun.net.httpserver.*;
import fr.moniptv.core.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
/** A provider with 20,000 series: the page must open with little memory. Run with -Xmx40m. */
public class BigSeriesTest {
  static final int N = Integer.getInteger("n", 20000);
  public static void main(String[] z) {
    int bad = 0;
    try {
      HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0); String plot = new String(new char[700]).replace("\0", "x");
      s.createContext("/player_api.php", x -> { x.sendResponseHeaders(200, 0); try (Writer w = new BufferedWriter(new OutputStreamWriter(x.getResponseBody(), StandardCharsets.UTF_8))) { w.write("[");
        for (int i = 0; i < N; i++) w.write((i > 0 ? ",\n" : "") + "{\"num\":" + i + ",\"name\":\"FR - S\\u00e9rie \\\"" + i + "\\\" [y]\",\"cover\":\"http:\\/\\/h\\/c.jpg\",\"plot\":\"R\\u00e9sum\\u00e9 " + i + " } ] \\\\\\\" " + plot + "\",\"cast\":\"A\",\"backdrop_path\":[\"http:\\/\\/h\\/b.jpg\"],\"youtube_trailer\":\"\",\"extra\":{\"a\":[1,{\"name\":\"piege\"}]}}"); w.write("]"); } });
      s.start(); Details.wikipedia = "http://127.0.0.1:1/w"; String b = "http://127.0.0.1:" + s.getAddress().getPort();
      long t = System.currentTimeMillis(); Details d = Details.find("Série \"" + (N - 5) + "\"", 0, true, b + "/series/u/p/1.mkv", "", new File(z[0]), true);
      if (!d.summary.startsWith("Résumé " + (N - 5) + " } ] \\\" xxx") || !d.poster.equals("http://h/c.jpg") || !d.backdrop.equals("http://h/b.jpg")) { bad++; System.out.println("ECHEC " + d.summary.substring(0, Math.min(40, d.summary.length())) + " " + d.poster); }
      System.out.println(N + " séries lues en " + (System.currentTimeMillis() - t) + " ms, mémoire maximale " + Runtime.getRuntime().maxMemory() / 1000000 + " Mo");
    } catch (Throwable e) { bad++; System.out.println("ECHEC " + e); }
    System.out.println(bad == 0 ? "grande offre : tests OK" : bad + " echecs"); System.exit(0);
  }
}
