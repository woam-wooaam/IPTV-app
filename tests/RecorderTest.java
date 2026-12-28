import fr.moniptv.core.*;
import java.io.*;
public class RecorderTest {
  /** Negative: slow for one second, then without limit. */
  static StreamRecorder.Speed speed(long v) { long t = System.currentTimeMillis(); return () -> v >= 0 ? v : System.currentTimeMillis() - t < 1000 ? -v : 0; }
  public static void main(String[] a) throws Exception {
    String b = "http://127.0.0.1:8099/";
    // path, max duration, stop after
    String[][] t = {{"redir","0","0"},{"fm/master.m3u8","0","0"},{"aes/v.m3u8","0","0"},{"live/v.m3u8","30000","0"},{"live/v.m3u8","0","6000"},{"drop.mp4","0","0"},{"stream","0","4000"},{"stream","3000","0"},{"drm.m3u8","0","0"},{"page.html","0","0"},{"nothere","0","0"},{"ts/muxed.m3u8","0","0"},{"redir","0","0","2000000"},{"drop.mp4","0","0","2000000"},{"flaky/v.m3u8","0","0"},{"redir","0","0","-1000000"},{"ts/levels.m3u8","0","0","0","720"},{"ts/levels.m3u8","0","0","0","2160"},{"ts/levels.m3u8","0","0","0","240"}};
    int i = 0;
    for (String[] x : t) {
      File d = new File(a[0], "r" + i++);
      StreamRecorder r = new StreamRecorder(b + x[0], null, null, null, d, Long.parseLong(x[1]), x.length > 3 ? speed(Long.parseLong(x[3])) : null, x.length > 4 ? Integer.parseInt(x[4]) : 1080);
      Thread th = new Thread(r);
      long t0 = System.currentTimeMillis();
      th.start();
      if (!x[2].equals("0")) { Thread.sleep(Long.parseLong(x[2])); r.stop(); }
      th.join(60000);
      System.out.println("r" + (i - 1) + " " + x[0] + " max=" + x[1] + " stop=" + x[2] + " -> fini=" + r.isFinished() + " " + r.bytes() + " octets, " + r.elapsedMs() + " ms, " + r.percent() + " %, reel " + (System.currentTimeMillis() - t0) + " ms, erreur=" + r.error());
    }
  }
}
