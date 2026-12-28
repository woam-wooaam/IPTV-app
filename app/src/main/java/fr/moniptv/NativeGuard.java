package fr.moniptv;

import com.google.android.exoplayer2.ext.ffmpeg.FfmpegLibrary;
import fr.moniptv.core.Http;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * Remembers crashes that Java does not see, and which part of the player to do without afterwards.
 * The choice is kept from one version to the next, until SINCE is raised once the cause is fixed.
 */
final class NativeGuard {
    static final String SOUND = "sound", PICTURE = "picture", SURFACE = "surface", ENGINE = "engine";

    /** Crashes seen by older versions no longer count: all came from calls that tools/Delambda.java now corrects. */
    private static final int SINCE = 25;

    private NativeGuard() {}

    private static native void install(String report);

    private static File report() { return new File(App.me.getFilesDir(), "native.txt"); }

    static void start() {
        if (FfmpegLibrary.isAvailable()) install(report().getPath());
    }

    /** Report of the last run, or an empty text. */
    static String take() {
        File f = report();
        if (!f.exists()) return "";
        try (InputStream in = new FileInputStream(f)) { return new String(Http.readAll(in, 20_000), StandardCharsets.UTF_8).trim(); } catch (IOException e) { return ""; } finally { f.delete(); }
    }

    /**
     * Android's own account of the crash, which names the functions. An app may read what its own
     * processes wrote in the system log. Empty when the device keeps nothing.
     */
    static String trace() {
        StringBuilder out = new StringBuilder();
        Process p = null;
        try {
            p = new ProcessBuilder("logcat", "-d", "-b", "main,crash", "-v", "brief", "DEBUG:V", "libc:F", "*:S").redirectErrorStream(true).start();
            java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8));
            String l;
            int lines = 0;
            while ((l = r.readLine()) != null) {
                int c = l.indexOf("): ");
                if (c < 0) continue;
                l = l.substring(c + 3).trim();
                if (l.startsWith("*** ***")) { out.setLength(0); lines = 0; } // keep the last crash only
                if (l.startsWith("pid:") && l.contains("name:")) out.append(l.substring(l.indexOf("name:")).replaceAll(" *>>>.*", "")).append('\n');
                else if (l.startsWith("Abort message")) out.append(l).append('\n');
                else if (l.matches("#\\d+ +pc .*") && lines++ < 14) {
                    String place = l.replaceFirst("^#\\d+ +pc +[0-9a-f]+ +", "").replaceAll(" \\(BuildId.*", "");
                    int f = place.indexOf(" (");
                    String file = f < 0 ? place : place.substring(0, f);
                    out.append(file.substring(file.lastIndexOf('/') + 1)).append(f < 0 ? "" : place.substring(f)).append('\n');
                }
            }
        } catch (IOException | RuntimeException e) {
            return "";
        } finally { if (p != null) p.destroy(); }
        return out.toString().trim();
    }

    /** After a crash while playing. Without a clear culprit, both suspects are left out. */
    static void avoid(String report) {
        boolean sound = report.contains("libffmpeg.so"), picture = !sound;
        if (!sound && !report.contains("boot-framework") && !report.contains("libhwui.so") && !report.contains("libgui.so")) sound = true;
        int v = Updater.installed(App.me).versionCode;
        android.content.SharedPreferences.Editor e = App.state().edit();
        if (avoided(SURFACE)) e.putInt(ENGINE, v); // the fallback display did not help: another player
        if (sound) e.putInt(SOUND, v);
        if (picture) e.putInt(PICTURE, v).putInt(SURFACE, v);
        e.commit();
    }

    static boolean avoided(String part) { return App.state().getInt(part, 0) >= SINCE; }
}
