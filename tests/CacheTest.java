import fr.moniptv.core.DiskCache;
import java.io.*;
import java.util.concurrent.*;
public class CacheTest {
  static int bad;
  static void ok(boolean b, String what) { if (!b) { bad++; System.out.println("ECHEC " + what); } }
  static File file(File d, String n, int size, long age) throws IOException { d.mkdirs(); File f = new File(d, n); try (OutputStream o = new FileOutputStream(f)) { o.write(new byte[size]); } f.setLastModified(System.currentTimeMillis() - age); return f; }
  public static void main(String[] z) throws Exception {
    File a = new File(z[0], "a"), b = new File(z[0], "b"); long day = 24L * 3600 * 1000;
    DiskCache c = new DiskCache(1000, a, b); ok(c.used() == 0, "dossiers absents");
    for (int i = 0; i < 10; i++) c.added(file(i % 2 == 0 ? a : b, "f" + i, 100, (20 - i) * day));
    ok(c.used() == 1000, "taille " + c.used()); ok(new File(a, "f0").exists(), "rien à supprimer");
    DiskCache.touch(new File(a, "f0")); // the oldest one has just been used
    c.added(file(a, "new", 100, 0));
    ok(c.used() == 800, "après nettoyage " + c.used()); ok(new File(a, "f0").exists() && new File(a, "new").exists(), "images récentes gardées"); ok(!new File(b, "f1").exists() && !new File(a, "f2").exists() && !new File(b, "f3").exists() && new File(a, "f4").exists(), "plus anciennes supprimées");
    ok(new DiskCache(1000, a, b).used() == 800, "taille relue"); c.setLimit(500); ok(c.used() == 400, "limite réduite " + c.used()); c.clear(); ok(c.used() == 0 && a.list().length == 0, "vidé");
    c.setLimit(50000); ExecutorService p = Executors.newFixedThreadPool(4); for (int i = 0; i < 2000; i++) { int n = i; p.execute(() -> { try { File f = file(a, "t" + n, 100, 0); c.added(f); DiskCache.touch(f); } catch (Exception e) { bad++; e.printStackTrace(); } }); } p.shutdown(); p.awaitTermination(60, TimeUnit.SECONDS);
    // A file seen by a clean-up before its own added() call counts twice until the next clean-up: never too low, at most one file per thread.
    long real = 0; for (File f : a.listFiles()) real += f.length(); ok(real <= 50000 && c.used() >= real && c.used() - real <= 400, "en parallèle " + c.used() + " / " + real);
    System.out.println(bad == 0 ? "cache : tests OK" : bad + " echecs");
  }
}
