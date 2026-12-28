import fr.moniptv.core.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
public class ShareTest {
  static int bad;
  static void eq(Object got, Object want) { if (!Objects.equals(String.valueOf(got), String.valueOf(want))) { bad++; System.out.println("ECHEC attendu=" + want + " obtenu=" + got + "  (" + new Throwable().getStackTrace()[1].getLineNumber() + ")"); } }
  static String[] ask(String m, String u, String range) throws IOException { HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection(); c.setRequestMethod(m); if (range != null) c.setRequestProperty("Range", range); int code = c.getResponseCode(); InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream(); return new String[] {String.valueOf(code), in == null ? "" : new String(Http.readAll(in, 9999999), StandardCharsets.UTF_8), String.valueOf(c.getHeaderField("Content-Disposition")), String.valueOf(c.getHeaderField("Content-Range"))}; }
  public static void main(String[] z) throws Exception {
    // QR codes are written as text; tests/qr_check.py reads them back.
    if (z.length > 1) try (Writer w = new FileWriter(z[1])) { for (String s : new String[] {"A", "http://192.168.1.25:8090/abcd2345/", "http://10.0.0.1:41234/zzzzzzzz/", "x".repeat(32), "é".repeat(20), "y".repeat(78), "z".repeat(106), "w".repeat(17), "v".repeat(18)}) { w.write("#" + s + "\n"); for (boolean[] r : Qr.encode(s)) { StringBuilder b = new StringBuilder(); for (boolean on : r) b.append(on ? '1' : '0'); w.write(b + "\n"); } } }
    File f = new File(z[0]); byte[] d = new byte[200000]; new Random(1).nextBytes(d); for (int i = 0; i < d.length; i++) d[i] = (byte) ('a' + (d[i] & 15)); Files.write(f.toPath(), d); String all = new String(d, StandardCharsets.UTF_8);
    int[] step = {0}; ShareServer s = new ShareServer(new ShareServer.Source() {
      public List<ShareServer.Item> items() { ShareServer.Item i = new ShareServer.Item(); i.id = "r1"; i.title = "<script>alert(1)</script> \"L'été\""; i.about = "3 Go"; return Arrays.asList(i); }
      public void prepare(String id) { step[0] = 1; }
      public int progress(String id) { return !id.equals("r1") ? ShareServer.FAILED : step[0] == 0 ? 0 : (step[0] += 50) > 100 ? 100 : step[0]; }
      public String problem(String id) { return "Espace \"plein\""; }
      public ShareServer.Content open(String id, boolean original) { if (!id.equals("r1")) return null; ShareServer.Content c = new ShareServer.Content(); c.file = f; c.name = "L'été à \"Paris\".mp4"; c.type = "video/mp4"; return c; } });
    String u = s.url("127.0.0.1"), root = u.substring(0, u.length() - 10);
    String[] r = ask("GET", u, null); eq(r[0], "200"); eq(r[1].contains("<script>alert"), false); eq(r[1].contains("&lt;script&gt;alert(1)&lt;/script&gt; &quot;L&#39;été&quot;"), true);
    eq(ask("GET", root + "/", null)[0], "404"); eq(ask("GET", root + "/aaaaaaaa/file/r1", null)[0], "404"); eq(ask("GET", u + "file/../../x", null)[0], "404"); eq(ask("GET", u + "file/nope", null)[0], "404"); eq(ask("GET", u + "prepare/r1", null)[0], "404");
    eq(ask("GET", u + "status/r1", null)[1], "{\"progress\":0,\"problem\":\"\"}"); eq(ask("POST", u + "prepare/r1", null)[0], "200"); eq(ask("GET", u + "status/r1", null)[1], "{\"progress\":51,\"problem\":\"\"}"); eq(ask("GET", u + "status/r9", null)[1], "{\"progress\":-1,\"problem\":\"Espace \\\"plein\\\"\"}");
    r = ask("GET", u + "file/r1", null); eq(r[1].equals(all), true); eq(r[2], "attachment; filename=\"l_ete a _paris_.mp4\"; filename*=UTF-8''L%27%C3%A9t%C3%A9%20%C3%A0%20%22Paris%22.mp4");
    r = ask("GET", u + "file/r1", "bytes=100000-"); eq(r[0] + r[3], "206bytes 100000-199999/200000"); eq(r[1].equals(all.substring(100000)), true); eq(ask("GET", u + "original/r1", "bytes=5-9")[1], all.substring(5, 10)); eq(ask("GET", u + "file/r1", "bytes=-3")[1], all.substring(199997)); eq(ask("GET", u + "file/r1", "bytes=200000-")[0], "416"); eq(ask("GET", u + "file/r1", "bytes=x")[0], "200");
    ExecutorService p = Executors.newFixedThreadPool(12); List<Future<Boolean>> l = new ArrayList<>(); for (int i = 0; i < 40; i++) l.add(p.submit(() -> ask("GET", u + "file/r1", null)[1].equals(all))); for (Future<Boolean> x : l) eq(x.get(), true); p.shutdown(); eq(s.downloads(), 0);
    // Leaving the screen cuts a download that is running.
    try (RandomAccessFile big = new RandomAccessFile(f, "rw")) { big.setLength(300_000_000L); } Socket k = new Socket("127.0.0.1", new URL(u).getPort()); k.getOutputStream().write(("GET " + new URL(u).getPath() + "file/r1 HTTP/1.1\r\n\r\n").getBytes()); k.getInputStream().read(new byte[1000]); eq(s.downloads(), 1); s.stop(); long got = 0; int g; try { while ((g = k.getInputStream().read(new byte[65536])) > 0) got += g; } catch (IOException e) { } eq(got < 100_000_000, true);
    try { ask("GET", u, null); eq("ouvert", ""); } catch (IOException e) { }
    System.out.println(bad == 0 ? "partage : tests OK" : bad + " echecs"); System.exit(0);
  }
}
