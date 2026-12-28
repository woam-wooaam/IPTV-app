import com.sun.net.httpserver.*;
import fr.moniptv.core.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
/** Film and series pages, against simulated TMDB, Wikipedia and Xtream servers. */
public class DetailsTest {
  static int bad; static List<String> asked = Collections.synchronizedList(new ArrayList<>());
  static void eq(Object got, Object want) { if (!Objects.equals(String.valueOf(got), String.valueOf(want))) { bad++; System.out.println("ECHEC attendu=" + want + " obtenu=" + got + "  (" + new Throwable().getStackTrace()[1].getLineNumber() + ")"); } }
  static void t(String name, String title, int year, int s, int e) { Titles x = Titles.parse(name); eq(name + " -> " + x.title + "|" + x.year + "|" + x.season + "|" + x.episode, name + " -> " + title + "|" + year + "|" + s + "|" + e); }
  static Channel ch(String n) { Channel c = new Channel(); c.name = n; c.type = Channel.SERIES; c.url = "http://h/" + n; return c; }
  public static void main(String[] z) { try { run(z); } catch (Throwable e) { e.printStackTrace(); System.out.println("ECHEC"); } System.exit(0); }
  static void run(String[] z) throws Exception {
    t("Inception", "Inception", 0, 0, 0); t("FR - Inception (2010) [4K]", "Inception", 2010, 0, 0); t("|FR| Inception (2010)", "Inception", 2010, 0, 0); t("FR| Inception FHD MULTI", "Inception", 0, 0, 0);
    t("Inception.2010.MULTi.1080p.BluRay.x264", "Inception", 2010, 0, 0); t("Blade Runner 2049 (2017)", "Blade Runner 2049", 2017, 0, 0); t("Blade Runner 2049", "Blade Runner 2049", 0, 0, 0);
    t("1917", "1917", 0, 0, 0); t("1917 (2019)", "1917", 2019, 0, 0); t("2012 - 2009", "2012", 2009, 0, 0); t("4K-FR - Dune : Deuxième partie (2024)", "Dune : Deuxième partie", 2024, 0, 0);
    t("Spider-Man: No Way Home (2021) VF", "Spider-Man: No Way Home", 2021, 0, 0); t("E.T. l'extra-terrestre", "E.T. l'extra-terrestre", 0, 0, 0); t("X-Men", "X-Men", 0, 0, 0); t("Le Nom de la rose - 1986", "Le Nom de la rose", 1986, 0, 0);
    t("VF - Up", "Up", 0, 0, 0); t("WALL-E", "WALL-E", 0, 0, 0); t("Mission: Impossible", "Mission: Impossible", 0, 0, 0); t("IT (2017)", "IT", 2017, 0, 0); t("Multi (2020)", "Multi", 2020, 0, 0);
    t("FR - Dark S01 E02", "Dark", 0, 1, 2); t("Dark.S01E02.MULTi.1080p", "Dark", 0, 1, 2); t("Dark (2017) S02E08", "Dark", 2017, 2, 8); t("Lost 1x05 - Le Soleil blanc", "Lost", 0, 1, 5); t("Lupin Saison 2 Episode 3", "Lupin", 0, 2, 3); t("24 S01E01", "24", 0, 1, 1); t("The 100 (US) S03E01", "The 100", 0, 3, 1);
    eq(Titles.parse("FR - Dark S01 E02 - Mensonges [VF]").episodeTitle, "Mensonges");
    List<Channel> g = Shows.group(Arrays.asList(ch("Dark S02E01"), ch("FR - Dark S01 E10"), ch("Dark S01E02"), ch("Lost 1x05"), ch("Dark (2017) S01E01")));
    eq(g.size(), 3); eq(g.get(0).name + g.get(0).episodes.size() + g.get(0).episodes.get(0).name + g.get(0).episodes.get(1).episode, "Dark3Dark S01E0210");
    // The fast search for episodes must agree with the full one.
    for (String n : new String[] {"FR - Dark S01 E02", "Dark.S01E02.MULTi.1080p", "La.Casa.de.Papel.S2E10", "Dark (2017) S02E08", "Lost s1ep5", "Lost S01.E05", "Class S", "Les 7 S1", "SOS E12", "X S01E02E03", "Lost 1x05", "S01E01", "Films E2 S3"}) {
      Channel c = Shows.group(Arrays.asList(ch(n))).get(0); Titles w = Titles.parse(n);
      eq(n + ":" + Titles.key(c.name) + c.episodes.get(0).season + "/" + c.episodes.get(0).episode, n + ":" + Titles.key(w.title + (w.year > 0 ? w.year : "")) + w.season + "/" + w.episode);
    }
    List<Channel> big = new ArrayList<>(); for (int i = 0; i < 100000; i++) big.add(ch("FR - Série numéro " + i / 50 + "x (2019) S0" + (i % 5 + 1) + " E" + (i % 50))); long t0 = System.currentTimeMillis(); eq(Shows.group(big).size(), 2000); System.out.println("100 000 épisodes regroupés en " + (System.currentTimeMillis() - t0) + " ms");
    eq(Titles.score("Dune", 2021, "Dune", null, 1984) < 50, true); eq(Titles.score("Dune", 0, "Dune, première partie", "Dune: Part One", 2021) < 50, true); eq(Titles.score("Amélie", 0, "Amelie", null, 0), 80);

    HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0); String b = "http://127.0.0.1:" + s.getAddress().getPort();
    s.createContext("/", x -> { String u = x.getRequestURI().toString(); asked.add(u); String r = answer(u, x.getRequestHeaders().getFirst("Authorization")); byte[] d = (r == null ? "{}" : r).getBytes(StandardCharsets.UTF_8); x.sendResponseHeaders(r == null ? 404 : r.equals("401") ? 401 : 200, d.length); x.getResponseBody().write(d); x.close(); });
    s.start(); Details.tmdb = b + "/3"; Details.wikipedia = b + "/w/api.php"; File c = new File(z[0]);

    Details d = Details.find("Inception", 2010, false, b + "/movie/u/p/77.mkv", "k1", c, false);
    eq(d.title, "Inception"); eq(d.summary, "Résumé TMDB."); eq(d.trailer, "FRfrFRfrFR1"); eq(d.people, "Christopher Nolan"); eq(d.cast, "Leonardo DiCaprio, Elliot Page"); eq(d.line(), "2010 · 2 h 28 · Action, Science-Fiction · 8,4/10"); eq(d.poster, "https://image.tmdb.org/t/p/w500/p.jpg"); eq(d.source, "TMDB");
    eq(asked.toString().contains("/search/"), false); // the provider gave the TMDB number
    int n = asked.size(); eq(Details.find("Inception", 2010, false, b + "/movie/u/p/77.mkv", "k1", c, false).trailer, "FRfrFRfrFR1"); eq(asked.size(), n); // saved copy
    eq(Details.find("Inception", 0, false, "http://h/x.mp4", "k1", c, false).year, 2010);
    d = Details.find("Inception", 2010, false, b + "/movie/u/p/77.mkv", "", c, false); eq(d.summary, "Résumé du fournisseur."); eq(d.trailer, "PRprPRprPR1"); eq(d.source, "ton fournisseur"); eq(d.minutes, 148);
    d = Details.find("Inception", 2010, false, "http://h/x.mp4", "", c, true); eq(d.summary, "Dom Cobb est un voleur expérimenté dans l'art périlleux de l'extraction de secrets enfouis au plus profond de l'inconscient."); eq(d.source, "Wikipédia (CC BY-SA)"); eq(d.poster, "http://w/i.jpg");
    d = Details.find("Dark", 0, true, b + "/series/u/p/9.mkv", "", c, false); eq(d.summary, "Série du fournisseur."); eq(d.trailer, "SEseSEseSE1");
    d = Details.find("Dark", 0, true, "http://h/1.mkv", "eyJtoken", c, false); eq(d.line(), "2017 · 3 saisons"); eq(d.summary, "English text."); eq(d.people, "Baran bo Odar");
    eq(Details.find("Film inexistant", 0, false, "http://h/2.mkv", "k1", c, false).isEmpty(), true);
    try { Details.checkKey("mauvaise"); eq("clé acceptée", ""); } catch (Details.BadKey e) { } Details.checkKey("k1");
    try { Details.find("Inception", 1999, false, "http://h/3.mkv", "mauvaise", c, false); eq("clé acceptée", ""); } catch (Details.BadKey e) { }
    d = Details.find("Inception", 2010, false, b + "/movie/u/p/77.mkv", "mauvaise", c, true); eq(d.summary, "Résumé du fournisseur."); eq(d.notice.isEmpty(), false);
    s.stop(0); System.out.println(bad == 0 ? "fiches : tests OK" : bad + " echecs");
  }
  static String answer(String u, String auth) {
    if (u.startsWith("/3/")) {
      if (!u.contains("api_key=k1") && !"Bearer eyJtoken".equals(auth)) return "401";
      if (u.contains("/configuration")) return "{}";
      if (u.contains("/search/movie") && u.contains("query=Inception")) return "{\"results\":[{\"id\":5,\"title\":\"Inception: The Cobol Job\",\"release_date\":\"2010-12-07\"},{\"id\":27205,\"title\":\"Inception\",\"original_title\":\"Inception\",\"release_date\":\"2010-07-15\"}]}";
      if (u.contains("/search/tv")) return "{\"results\":[{\"id\":70523,\"name\":\"Dark\",\"original_name\":\"Dark\",\"first_air_date\":\"2017-12-01\"}]}";
      if (u.contains("/search/")) return "{\"results\":[]}";
      if (u.contains("/movie/27205?")) return "{\"title\":\"Inception\",\"overview\":\"Résumé TMDB.\",\"runtime\":148,\"release_date\":\"2010-07-15\",\"vote_average\":8.369,\"vote_count\":10,\"poster_path\":\"/p.jpg\",\"backdrop_path\":null,\"genres\":[{\"name\":\"Action\"},{\"name\":\"Science-Fiction\"}],\"credits\":{\"cast\":[{\"name\":\"Leonardo DiCaprio\"},{\"name\":\"Elliot Page\"}],\"crew\":[{\"job\":\"Producer\",\"name\":\"X\"},{\"job\":\"Director\",\"name\":\"Christopher Nolan\"}]},\"videos\":{\"results\":[{\"site\":\"YouTube\",\"type\":\"Trailer\",\"iso_639_1\":\"en\",\"official\":true,\"key\":\"ENenENenEN1\"},{\"site\":\"YouTube\",\"type\":\"Trailer\",\"iso_639_1\":\"fr\",\"key\":\"FRfrFRfrFR1\"}]}}";
      if (u.contains("/tv/70523?")) return "{\"name\":\"Dark\",\"overview\":\"\",\"first_air_date\":\"2017-12-01\",\"number_of_seasons\":3,\"created_by\":[{\"name\":\"Baran bo Odar\"}],\"translations\":{\"translations\":[{\"iso_639_1\":\"en\",\"data\":{\"overview\":\"English text.\"}}]}}";
      return null;
    }
    if (u.contains("get_vod_info&vod_id=77")) return "{\"info\":{\"tmdb_id\":27205,\"plot\":\"Résumé du fournisseur.\",\"youtube_trailer\":\"https://www.youtube.com/watch?v=PRprPRprPR1\",\"duration_secs\":8880,\"backdrop_path\":[\"http://h/b.jpg\"],\"rating\":\"8.3\"}}";
    if (u.contains("get_series")) return "[{\"name\":\"FR - Darkness\",\"plot\":\"non\"},{\"name\":\"FR - Dark (2017)\",\"plot\":\"Série du fournisseur.\",\"youtube_trailer\":\"SEseSEseSE1\",\"backdrop_path\":[]}]";
    if (u.contains("generator=search") && u.contains("Inception+film")) return "{\"query\":{\"pages\":[{\"pageid\":1,\"title\":\"Inception (musique)\",\"index\":1,\"description\":\"album\",\"extract\":\"Album de la bande originale\"},{\"pageid\":2,\"title\":\"Inception\",\"index\":2,\"description\":\"film de Christopher Nolan, sorti en 2010\",\"extract\":\"Inception est un film de science-fiction sorti en 2010.\",\"thumbnail\":{\"source\":\"http://w/i.jpg\"}}]}}";
    if (u.contains("pageids=2")) return "{\"query\":{\"pages\":[{\"pageid\":2,\"extract\":\"Inception est un film.\\n\\n\\n== Synopsis ==\\n\\n\\n=== Présentation générale ===\\nDom Cobb est un voleur expérimenté dans l'art périlleux de l'extraction de secrets enfouis au plus profond de l'inconscient.\\nLa fin du film.\\n\\n== Fiche technique ==\\nTitre\"}]}}";
    return u.startsWith("/w/") ? "{\"batchcomplete\":true}" : null;
  }
}
