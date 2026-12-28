package fr.moniptv;

import android.net.Uri;
import com.google.android.exoplayer2.ext.ffmpeg.FfmpegLibrary;
import fr.moniptv.core.Pieces;
import java.io.File;
import java.io.IOException;
import java.util.List;

/** Turns a recording into one MP4 file, without loss. The MP4 then replaces the original pieces. */
final class Remux {
    interface Progress {
        void on(int percent);
        boolean cancelled();
        /** One or more lines under the title. */
        default void say(String text) { }
    }

    private Remux() {}

    private static native int run(String in, String out, long[] state, long bytesPerSecond);

    /** True when the recording already is a single ordinary file. */
    static boolean ready(Recording r) {
        List<File> v = r.parts("video");
        return !v.isEmpty() && v.size() == Pieces.of(v.get(0)).size() && r.parts("audio").isEmpty() && !v.get(0).getName().endsWith(".ts") && !v.get(0).getName().endsWith(".aac");
    }

    /** One conversion at a time: it keeps the drive busy. */
    static synchronized File mp4(Recording r, Progress p) throws IOException {
        List<File> video = r.parts("video"), audio = r.parts("audio");
        if (video.isEmpty()) throw new IOException("Enregistrement introuvable");
        if (ready(r) && !r.paused()) return video.get(0);
        if (RecordService.isActive(r.dir)) throw new IOException("Enregistrement encore en cours");
        if (r.paused()) throw new IOException("Téléchargement incomplet : termine-le d'abord");
        // Several pieces without an index are one file that was cut: FFmpeg would only see the first.
        if (video.size() > 1 && !new File(r.dir, "index.m3u8").exists()) throw new IOException("Conversion impossible : fichier découpé pour ce stockage. Déplace-le d'abord vers un autre stockage, ou prends l'original");
        Uri before = r.playUri();
        if (before != null && before.toString().equals(PlayerActivity.playing)) throw new IOException("Enregistrement en cours de lecture : arrête-la d'abord");
        if (!FfmpegLibrary.isAvailable()) throw new IOException("Conversion indisponible sur cet appareil");
        long size = 0;
        for (File f : video) size += f.length();
        for (File f : audio) size += f.length();
        if (r.dir.getUsableSpace() < size + 100_000_000) throw new IOException("Il faut " + fr.moniptv.core.Text.size(size) + " libres sur ce stockage pour préparer le MP4");
        File index = new File(r.dir, "index.m3u8"), tmp = new File(r.dir, "conversion.tmp");
        long[] state = new long[4];
        long total = r.durationMs;
        Thread watch = new Thread(() -> {
            // The native code reads and writes the array: this only looks at it twice a second.
            try {
                while (true) {
                    Thread.sleep(500);
                    if (p.cancelled()) state[1] = 1;
                    p.on(total > 0 ? (int) Math.max(0, Math.min(99, state[0] * 100 / total)) : 0);
                }
            } catch (InterruptedException ignored) { }
        }, "remux-progress");
        watch.start();
        int result;
        try {
            result = run((index.exists() ? index : video.get(0)).getPath(), tmp.getPath(), state, Ui.isTv(App.me) ? 20_000_000 : 0);
        } finally { watch.interrupt(); }
        // Never replace the original by something that lost a large part of it.
        boolean good = result == 0 && state[2] + state[3] > 0 && tmp.length() > size * 6 / 10;
        if (!good) {
            tmp.delete();
            if (p.cancelled()) throw new IOException("Conversion annulée");
            throw new IOException(result == -27 || size > 4_000_000_000L && result < 0 ? "Fichier trop gros pour ce support (FAT32 s'arrête à 4 Go)" : "Conversion impossible (code " + result + "), prends le fichier d'origine");
        }
        File done = new File(r.dir, "video-000.mp4");
        if (!tmp.renameTo(done)) { tmp.delete(); throw new IOException("Écriture impossible"); }
        // The index goes first: from then on the MP4 is what gets played, even after a power cut.
        index.delete();
        for (String n : new String[] {"video.m3u8", "audio.m3u8"}) new File(r.dir, n).delete();
        for (File f : video) f.delete();
        for (File f : audio) f.delete();
        r.bytes = done.length();
        r.save();
        Uri after = r.playUri();
        if (before != null && after != null) {
            App.me.library.history.replace(before.toString(), after.toString());
            App.me.library.history.save();
        }
        return done;
    }
}
