import fr.moniptv.core.*;
import java.io.*;
import java.util.*;
public class LogoTest {
  static int bad;
  static void eq(Object got, Object want) { if (!Objects.equals(got, want)) { bad++; System.out.println("ECHEC attendu=" + want + " obtenu=" + got); } }
  static String find(LogoIndex x, String name, String... co) { Channel c = new Channel(); c.name = name; c.countries = co; return x.find(c); }
  // channels.csv logos.csv playlist...
  public static void main(String[] a) throws Exception {
    eq(Http.clean(" http://h/mon logo é.png?a=%20b "), "http://h/mon%20logo%20%C3%A9.png?a=%20b"); eq(Http.clean("//h/x.png"), "https://h/x.png");
    long t = System.currentTimeMillis(), m0 = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
    LogoIndex x = new LogoIndex(new FileInputStream(a[0]), new FileInputStream(a[1])); System.gc();
    System.out.println("index " + (System.currentTimeMillis() - t) + " ms, " + (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory() - m0) / 1000000 + " Mo");
    String tf1 = find(x, "TF1", "FR"); System.out.println(tf1);
    for (String n : new String[] {"|FR| TF1 FHD", "FR: TF1 HD", "FR - TF1 ᴴᴰ", "TF1 (1080p) [Not 24/7]", "TF1 4K HEVC"}) eq(find(x, n, "FR"), tf1);
    if (tf1 == null || !tf1.contains("QxHt9NC")) { bad++; System.out.println("ECHEC logo TF1"); }
    for (String n : new String[] {"FR| CANAL+ SPORT HD", "FR| BFM TV", "FR| FRANCE 2 UHD", "FR| ARTE", "FR| W9 HD", "FR| CNEWS", "BE| RTL TVI", "FR| BEIN SPORTS 1 HD", "FR| RMC DECOUVERTE", "FR| L'EQUIPE"}) System.out.println("  " + n + " -> " + find(x, n, n.substring(0, 2)));
    eq(find(x, "Film inconnu xyz"), null);
    for (int i = 2; i < a.length; i++) { List<Channel> l = new M3uParser().parse(new FileInputStream(a[i])); int id = 0, nm = 0, same = 0, wrong = 0; t = System.currentTimeMillis();
      for (Channel c : l) { String truth = x.find(c); if (truth != null) id++; String k = c.tvgId; c.tvgId = null; String g = x.find(c); if (g != null) nm++; if (truth != null && g != null) { if (g.equals(truth)) same++; else if (wrong++ < 4) System.out.println("  differe: " + c.name + " / " + k); } }
      System.out.println(a[i] + ": " + l.size() + " chaines, logo avec id " + id + ", par nom seul " + nm + " (identiques " + same + ", differents " + wrong + "), " + (System.currentTimeMillis() - t) + " ms"); }
    System.out.println(bad == 0 ? "logos : tests OK" : bad + " echecs");
  }
}
