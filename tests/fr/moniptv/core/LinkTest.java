package fr.moniptv.core;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
/** Phone and TV talking to each other on this computer, with cuts, refusals and intruders. */
public class LinkTest {
  static int bad;
  static void eq(Object got, Object want) { if (!Objects.equals(String.valueOf(got), String.valueOf(want))) { bad++; System.out.println("ECHEC attendu=" + want + " obtenu=" + got + "  (" + new Throwable().getStackTrace()[1].getLineNumber() + ")"); } }
  interface Act { void run() throws Exception; }
  static String fails(Act a) { try { a.run(); return "aucune erreur"; } catch (Exception e) { return e.getClass().getSimpleName() + ": " + e.getMessage(); } }
  static final Map<String, String> tokens = new ConcurrentHashMap<>(); static final List<String> asked = new CopyOnWriteArrayList<>(), got = new CopyOnWriteArrayList<>(); static volatile Boolean reply = true; static Receiver rx; static File base; static boolean failStore; static int number;
  static final Sender.Progress GO = new Sender.Progress() { public void sent(long a, long b) { } public boolean cancelled() { return false; } };
  static class Tv implements Receiver.Host {
    public String name() { return "Salon « été »"; } public String token(String p) { return tokens.get(p); }
    public void ask(String p, String n, String c) { asked.add(n + "/" + c); if (reply != null) new Thread(() -> { try { Thread.sleep(300); } catch (InterruptedException e) { } rx.answer(p, reply); }).start(); }
    public void accepted(String p, String n, String t) { tokens.put(p, t); } public File folder() { return base; } public void started(String t, String f) { got.add("début " + t); }
    public void received(Receiver.Received r) throws IOException { if (failStore) throw new IOException("x"); File to = new File(base, "R" + number++); if (!r.dir.renameTo(to)) throw new IOException("rename"); got.add(r.title + "|" + r.logo + "|" + r.from + "|" + r.started + "|" + r.durationMs + "|" + to.getPath()); }
  }
  /** Relay that cuts the connection after some bytes, like a bad Wi-Fi. */
  static int relay(int port, int[] cuts) throws IOException { ServerSocket s = new ServerSocket(0); new Thread(() -> { int k = 0; try { while (true) { Socket a = s.accept(), b = new Socket("127.0.0.1", port); int limit = k < cuts.length ? cuts[k] : Integer.MAX_VALUE; k++; pump(a, b, limit); pump(b, a, Integer.MAX_VALUE); } } catch (IOException e) { } }).start(); return s.getLocalPort(); }
  static void pump(Socket a, Socket b, int limit) { new Thread(() -> { byte[] d = new byte[4096]; int n; long t = 0; try { while ((n = a.getInputStream().read(d)) > 0) { b.getOutputStream().write(d, 0, n); if ((t += n) > limit) break; } } catch (IOException e) { } try { a.close(); } catch (IOException e) { } try { b.close(); } catch (IOException e) { } }).start(); }
  static Sender.Item item(File f, String key) { Sender.Item i = new Sender.Item(); i.file = f; i.title = "Film d'été \"1\"\n"; i.logo = "http://h/l.png"; i.key = key; i.started = 5; i.durationMs = 7; return i; }
  public static void main(String[] z) { try { run(new File(z[0])); } catch (Throwable e) { e.printStackTrace(); bad++; } System.out.println(bad == 0 ? "envoi vers la TV : tests OK" : bad + " echecs"); System.exit(0); }
  static void run(File dir) throws Exception {
    base = new File(dir, "tv"); base.mkdirs(); File f = new File(dir, "film.mp4"); byte[] d = new byte[30_000_000]; new Random(3).nextBytes(d); Files.write(f.toPath(), d);
    rx = new Receiver(new Tv(), 0, 0); int port = rx.port(); String id = "0123456789abcdef", id2 = "ffffffffffffffff", k1 = "aaaaaaaaaaaaaaaa";
    List<Sender.Tv> l = Sender.ask(Arrays.asList(InetAddress.getByName("127.0.0.1")), rx.searchPort()); eq(l.size(), 1); eq(l.get(0).name + l.get(0).port, "Salon « été »" + port); eq(Sender.at("127.0.0.1", port, 500).name, "Salon « été »"); eq(Sender.at("127.0.0.1", 1, 300), null);
    Sender.Tv tv = l.get(0); Sender s = new Sender(tv, id, "Pixel", null);
    eq(fails(() -> s.send(item(f, k1), GO)), "Unknown: La TV ne reconnaît plus ce téléphone"); // never accepted
    reply = false; eq(fails(() -> new Sender(tv, id2, "Intrus", null).introduce("1111", GO)), "IOException: Demande refusée sur la TV"); eq(tokens.size(), 0);
    reply = true; String t = s.introduce("4821", GO); eq(t.length(), 48); eq(asked, "[Intrus/1111, Pixel/4821]"); eq(new Sender(tv, id, "Pixel", t).introduce("9999", GO), t); eq(asked.size(), 2); // known: no new question
    eq(fails(() -> new Sender(tv, id, "Pixel", "00").send(item(f, k1), GO)), "Unknown: La TV ne reconnaît plus ce téléphone");
    s.send(item(f, k1), GO); eq(got.get(1).startsWith("Film d'été \"1\"|http://h/l.png|Pixel|5|7|"), true); eq(Arrays.equals(Files.readAllBytes(new File(got.get(1).split("\\|")[5], "video-000.mp4").toPath()), d), true); eq(new File(base, ".reception").list().length, 0);
    // Wi-Fi cut four times: it resumes and the file is intact.
    Sender.Tv far = new Sender.Tv(); far.address = "127.0.0.1"; far.port = relay(port, new int[] {5_000_000, 200, 9_000_000, 3_000_000}); got.clear(); long[] max = {0}; long t0 = System.currentTimeMillis();
    new Sender(far, id, "Pixel", t).send(item(f, "bbbbbbbbbbbbbbbb"), new Sender.Progress() { public void sent(long a, long b) { max[0] = Math.max(max[0], a); } public boolean cancelled() { return false; } });
    eq(Arrays.equals(Files.readAllBytes(new File(got.get(got.size() - 1).split("\\|")[5], "video-000.mp4").toPath()), d), true); eq(max[0], d.length); eq(got.size() <= 3, true);
    // Cancelled, then sent again: only the rest travels.
    boolean[] stop = {false}; eq(fails(() -> s.send(item(f, "cccccccccccccccc"), new Sender.Progress() { public void sent(long a, long b) { if (a > 12_000_000) stop[0] = true; } public boolean cancelled() { return stop[0]; } })), "IOException: Envoi annulé"); Thread.sleep(500);
    long[] first = {-1}; s.send(item(f, "cccccccccccccccc"), new Sender.Progress() { public void sent(long a, long b) { if (first[0] < 0) first[0] = a; } public boolean cancelled() { return false; } }); eq(first[0] > 1_000_000, true); eq(Arrays.equals(Files.readAllBytes(new File(got.get(got.size() - 1).split("\\|")[5], "video-000.mp4").toPath()), d), true);
    failStore = true; eq(fails(() -> s.send(item(f, "dddddddddddddddd"), GO)), "Refused: Rangement impossible sur la TV"); failStore = false;
    // Strange requests: a browser, a path as key, a huge line.
    for (String q : new String[] {"GET / HTTP/1.1\r\n\r\n", "{\"op\":\"send\",\"id\":\"" + id + "\",\"token\":\"" + t + "\",\"key\":\"../../x\",\"size\":5,\"ext\":\"mp4\"}\n", "{\"op\":\"send\",\"id\":\"" + id + "\",\"token\":\"" + t + "\",\"key\":\"" + k1 + "\",\"size\":5,\"ext\":\"sh\"}\n", "{" + new String(new char[20000]).replace("\0", "a") + "\n"})
      try (Socket c = new Socket("127.0.0.1", port)) { c.setSoTimeout(3000); int n = -1; try { c.getOutputStream().write(q.getBytes()); n = c.getInputStream().read(); } catch (SocketException e) { } eq(n, -1); }
    eq(rx.busy(), false); eq(Receiver.home(InetAddress.getByName("8.8.8.8")), false); eq(Receiver.home(InetAddress.getByName("192.168.1.9")), true); rx.stop(); eq(Sender.at("127.0.0.1", port, 300), null);
  }
}
