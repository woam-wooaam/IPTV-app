import fr.moniptv.core.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
public class ParserTest {
  static int bad;
  static void eq(Object got, Object want) { if (!Objects.equals(String.valueOf(got), String.valueOf(want))) { bad++; System.out.println("ECHEC attendu=" + want + " obtenu=" + got); } }
  static Channel one(String inf, String url) throws IOException { return new M3uParser().parse(new ByteArrayInputStream(("#EXTM3U\n" + inf + "\n" + url + "\n").getBytes(StandardCharsets.UTF_8))).get(0); }
  static String c(Channel c) { return String.join(",", c.countries); }
  public static void main(String[] a) throws Exception {
    Channel x = one("#EXTINF:-1 tvg-id=\"BBCNews.uk@SD\" tvg-logo=\"http://l/a,b.png\" group-title=\"News;Public\",BBC News, HD (1080p)", "http://h/a.m3u8|User-Agent=Foo&Referer=http://r/");
    eq(x.name, "BBC News, HD (1080p)"); eq(c(x), "GB"); eq(x.logo, "http://l/a,b.png"); eq(x.groups.length, 2); eq(x.userAgent, "Foo"); eq(x.referrer, "http://r/"); eq(x.url, "http://h/a.m3u8");
    eq(c(one("#EXTINF:-1 group-title=\"|FR| CINEMA\",X", "http://h/1")), "FR");
    eq(c(one("#EXTINF:-1 group-title=\"FRANCE HD\",X", "http://h/1")), "FR");
    eq(c(one("#EXTINF:-1 group-title=\"Sport\",BE: RTBF", "http://h/1")), "BE");
    eq(c(one("#EXTINF:-1 group-title=\"Sport\",HD - Eurosport", "http://h/1")), "");
    eq(c(one("#EXTINF:-1 group-title=\"Sport\",TV5 Monde", "http://h/1")), "");
    eq(c(one("#EXTINF:-1 group-title=\"South Korea\",X", "http://h/1")), "KR");
    eq(c(one("#EXTINF:-1 group-title=\"日本 / Japan\",X", "http://h/1")), "JP");
    eq(c(one("#EXTINF:-1 group-title=\"Algérie\",X", "http://h/1")), "DZ");
    eq(c(one("#EXTINF:-1 group-title=\"Nigeria\",X", "http://h/1")), "NG");
    eq(c(one("#EXTINF:-1 group-title=\"News (ES)\",X", "http://h/1")), "ES");
    eq(c(one("#EXTINF:-1 group-title=\"Musique\",X", "http://h/1")), "");
    eq(one("#EXTINF:-1 group-title=\"FR FILMS\",Film", "http://h/movie/u/p/1.mkv").type, 1);
    eq(one("#EXTINF:-1 group-title=\"x\",Dark S01 E02", "http://h/u/p/1.mkv").type, 2);
    eq(one("#EXTINF:-1 group-title=\"x\",Dark", "http://h/series/u/p/1.mkv").type, 2);
    eq(one("#EXTINF:-1 tvg-name=\"a \"b\" c\" group-title=\"G\",N", "http://h/1").groups[0], "G");
    String[][] groups = {{"FR FILMS","FR"},{"SPORT FR","FR"},{"EU | FR | SPORT","FR"},{"VOD - FR","FR"},{"Films français","FR"},{"FILMS VF","FR"},{"Séries VOSTFR","FR"},{"🇫🇷 Cinéma","FR"},{"🇧🇪 | RTL","BE"},{"BE IN SPORTS",""},{"beIN SPORTS",""},
      {"AR | BEIN","XA"},{"Arabic Movies","XA"},{"EN | MOVIES","XE"},{"USA NEWS","US"},{"US | SPORTS","US"},{"UK| SKY SPORTS","GB"},{"[DE] KINO","DE"},{"GER | BUNDESLIGA","DE"},{"SP | DEPORTES","ES"},{"EX-YU | SPORT","XY"},{"TURKISH","TR"},{"AF | SENEGAL","XF"},{"Senegal","SN"},
      {"4K UHD",""},{"VIP | PPV",""},{"TV | HD",""},{"KIDS",""},{"DOCUMENTAIRES",""},{"NO LIMIT",""},{"LA SELECTION",""},{"Action",""},{"24/7 SHOWS",""},{"SUISSE | RTS","CH"},{"QC | TVA","CA"},{"Canada FR","CA"},{"NETFLIX",""},{"AMAZON PRIME",""},{"DISNEY+",""},{"NOUVEAUTÉS 2024",""},{"Romance",""},{"ALL | FILMS",""}};
    for (String[] g : groups) eq(g[0] + "=" + c(one("#EXTINF:-1 group-title=\"" + g[0] + "\",X", "http://h/1")), g[0] + "=" + g[1]);
    String[][] names = {{"4K-FR - TF1","FR"},{"FR FHD: TF1","FR"},{"🇮🇹 Rai 1","IT"},{"AR: MBC 1","XA"},{"TF - 1",""},{"RTL - Luxembourg",""},{"Star Wars: Episode IV",""},{"CSI: Miami",""},{"IT",""},{"Us - 2019",""},{"M6",""},{"Dune FRENCH 1080p","FR"},{"|UK| BBC","GB"},{"Mission: Impossible",""}};
    for (String[] g : names) eq(g[0] + "=" + c(one("#EXTINF:-1," + g[0], "http://h/1")), g[0] + "=" + g[1]);
    eq(c(one("#EXTINF:-1 tvg-id=\"TF1.fr\" group-title=\"BE | GENERAL\",TF1", "http://h/1")), "BE,FR"); eq(c(one("#EXTINF:-1 tvg-language=\"French\",X", "http://h/1")), "FR");
    StringBuilder b = new StringBuilder("#EXTM3U\n#EXTINF:-1,##### FRANCE #####\nhttp://h/0\n#EXTINF:-1,TF1\nhttp://h/1\n#EXTINF:-1,=== SPORT ===\nhttp://h/2\n#EXTINF:-1,Eurosport\nhttp://h/3\n#EXTINF:-1,*** X\nhttp://h/4\n");
    for (int i = 0; i < 10; i++) b.append("#EXTINF:-1 group-title=\"Sport\",").append(i < 7 ? "FR: S" : "S").append(i).append("\nhttp://h/s").append(i).append("\n");
    List<Channel> p = new M3uParser().parse(new ByteArrayInputStream(b.toString().getBytes(StandardCharsets.UTF_8)));
    eq(p.size(), 13); eq(p.get(0).name + c(p.get(0)), "TF1FR"); eq(p.get(1).name + c(p.get(1)), "Eurosport"); eq(c(p.get(12)), "FR");
    System.out.println(bad == 0 ? "tests unitaires OK" : bad + " echecs");
    for (String f : a) { long t = System.currentTimeMillis(); List<Channel> l = new M3uParser().parse(new FileInputStream(f));
      Map<String,Integer> k = new TreeMap<>(); int none = 0; for (Channel ch : l) { if (ch.countries.length == 0) { none++; if (none < 6) System.out.println("  sans pays: " + ch.name + " | " + String.join(";", ch.groups)); } for (String s : ch.countries) k.merge(s, 1, Integer::sum); }
      int[] ty = new int[3]; for (Channel ch : l) ty[ch.type]++;
      System.out.println(f + ": " + l.size() + " entrees, types " + Arrays.toString(ty) + ", " + k.size() + " pays, sans pays " + none + ", " + (System.currentTimeMillis() - t) + " ms; FR=" + k.get("FR") + " GB=" + k.get("GB")); }
  }
}
