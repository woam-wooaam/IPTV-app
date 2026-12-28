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
 * The choice lasts until the next version of the app.
 */
final class NativeGuard {
    static final String SOUND = "sound", PICTURE = "picture";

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

    /** After a crash while playing. Without a clear culprit, both suspects are left out. */
    static void avoid(String report) {
        boolean sound = report.contains("libffmpeg.so"), picture = report.contains("libhwui.so") || report.contains("libgui.so");
        if (!sound && !picture) sound = picture = true;
        int v = Updater.installed(App.me).versionCode;
        android.content.SharedPreferences.Editor e = App.state().edit();
        if (sound) e.putInt(SOUND, v);
        if (picture) e.putInt(PICTURE, v);
        e.commit();
    }

    static boolean avoided(String part) { return App.state().getInt(part, 0) == Updater.installed(App.me).versionCode; }
}
