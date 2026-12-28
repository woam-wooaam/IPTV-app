package fr.moniptv;
import fr.moniptv.core.Shrink;
import java.io.*;
import java.nio.file.Files;
/** Plays the device's encoder. */
final class Compressor {
    static final class Source { java.util.List<Shrink.Option> options; long ms = 60_000; }
    static volatile String fail = "";
    static volatile int difference = 5;
    static Source look(File in, long bytes) { Source s = new Source(); s.options = Shrink.options(1920, 1080, 25, 1_000_000_000L, 600_000, 0, true, 2); for (Shrink.Option o : s.options) o.bytes = 1000; return s; }
    static void run(File in, File out, Source s, Shrink.Option o, Remux.Progress p, java.util.concurrent.Callable<Boolean> wait) throws IOException {
        Files.write(out.toPath(), new byte[1000]);
        for (int i = 0; i <= 100; i += 5) {
            try { while (wait.call()) Thread.sleep(5); Thread.sleep(8); } catch (Exception e) { throw new IOException(e); }
            if (p.cancelled()) throw new IOException("Compression annulée");
            if (i > 40 && !fail.isEmpty()) throw new IOException(fail);
            p.on(i);
        }
    }
    static int difference(File a, File b, long ms) { return difference; }
}
