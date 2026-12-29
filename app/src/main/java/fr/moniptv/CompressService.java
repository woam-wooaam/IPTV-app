package fr.moniptv;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.widget.Toast;
import fr.moniptv.core.Shrink;
import fr.moniptv.core.Text;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Compresses recordings one after the other, also while the app is in the background. The original is never touched here. */
public final class CompressService extends Service {
    private static final String STOP = "stop";
    private static final int ONGOING = 3, RESULT = 4;

    private static final class Work {
        final Recording info;
        /** Wanted size of the picture; both 0 for the size of the original. */
        final int width, height;
        volatile boolean cancelled;
        volatile int percent = -1;
        volatile String step = "En attente de compression";
        long began;

        Work(Recording r, int w, int h) { info = r; width = w; height = h; }
    }

    /** The first one is being compressed. Guarded by itself. */
    private static final List<Work> WORKS = new ArrayList<>();
    private static boolean active;

    private PowerManager.WakeLock wake;

    private static Work work(File dir) {
        synchronized (WORKS) {
            for (Work w : WORKS) if (w.info.dir.equals(dir)) return w;
            return null;
        }
    }

    static boolean busy(File dir) { return work(dir) != null; }
    static java.util.Set<String> folders() {
        java.util.Set<String> s = new java.util.HashSet<>();
        synchronized (WORKS) { for (Work w : WORKS) s.add(w.info.dir.getPath()); }
        return s;
    }

    static boolean running() { synchronized (WORKS) { return !WORKS.isEmpty(); } }

    /** One line, or null when this recording is not being compressed. */
    static String about(File dir) {
        Work w = work(dir);
        if (w == null) return null;
        if (w.percent < 0) return w.step;
        String s = w.step + " · " + w.percent + " %";
        if (PlayerActivity.playing != null) return s + " · attend la fin de la vidéo";
        long passed = System.currentTimeMillis() - w.began;
        return w.percent < 2 ? s : s + " · reste " + left(passed * (100 - w.percent) / w.percent);
    }

    private static String left(long ms) {
        long m = Math.max(1, ms / 60_000);
        return m < 60 ? m + " min" : m / 60 + " h " + (m % 60 < 10 ? "0" : "") + m % 60;
    }

    static void cancel(File dir) {
        Work w = work(dir);
        if (w == null) return;
        w.cancelled = true;
        synchronized (WORKS) { if (WORKS.indexOf(w) > 0) WORKS.remove(w); }
        RecordService.tell();
    }

    static void start(Context c, Recording r, Shrink.Option o) {
        if (busy(r.dir)) return;
        Work w = new Work(r, o.width, o.height);
        synchronized (WORKS) { WORKS.add(w); }
        try {
            Intent i = new Intent(c, CompressService.class);
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
        } catch (RuntimeException e) {
            synchronized (WORKS) { WORKS.remove(w); }
            Toast.makeText(App.me, "Android a refusé de lancer la compression", Toast.LENGTH_LONG).show();
        }
        RecordService.tell();
    }

    /** Removes what an interrupted compression left behind. Reads the disk. */
    static void clean(List<Recording> l) {
        for (Recording r : l) if (!busy(r.dir)) new File(r.dir, Recording.PART).delete();
    }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager m = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            m.createNotificationChannel(new NotificationChannel("compress", "Compression", NotificationManager.IMPORTANCE_LOW));
            m.createNotificationChannel(new NotificationChannel("done", "Enregistrements terminés", NotificationManager.IMPORTANCE_DEFAULT));
        }
        wake = ((PowerManager) getSystemService(POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "moniptv:compress");
        wake.setReferenceCounted(false);
    }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        startForeground(ONGOING, note("Compression", "Préparation", true));
        if (i != null && STOP.equals(i.getAction())) {
            synchronized (WORKS) {
                for (Work w : WORKS) w.cancelled = true;
                while (WORKS.size() > 1) WORKS.remove(1);
            }
            RecordService.tell();
        }
        if (!active) next();
        return START_NOT_STICKY;
    }

    private void next() {
        Work w;
        synchronized (WORKS) { w = WORKS.isEmpty() ? null : WORKS.get(0); }
        active = w != null;
        if (w == null) {
            if (wake.isHeld()) wake.release();
            stopForeground(true);
            stopSelf();
            return;
        }
        wake.acquire();
        new Thread(() -> {
            android.os.Process.setThreadPriority(10);
            String text;
            boolean good = false;
            try {
                text = compress(w);
                good = true;
            } catch (IOException | RuntimeException e) {
                new File(w.info.dir, Recording.PART).delete();
                text = w.cancelled ? null : Library.explain(e);
            } catch (OutOfMemoryError e) {
                new File(w.info.dir, Recording.PART).delete();
                text = "Mémoire insuffisante";
            }
            String message = text, title = good ? "Compression terminée" : "Compression impossible";
            App.UI.post(() -> {
                synchronized (WORKS) { WORKS.remove(w); }
                if (message != null) {
                    ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(RESULT + w.info.dir.hashCode() % 1000 * 10, note(title, w.info.title + " · " + message, false));
                    Toast.makeText(App.me, title + "\n" + w.info.title + "\n" + message, Toast.LENGTH_LONG).show();
                }
                RecordService.changed();
                next();
            });
        }, "compress").start();
    }

    private String compress(Work w) throws IOException {
        Recording r = w.info;
        if (w.cancelled) throw new IOException("Compression annulée");
        w.began = System.currentTimeMillis();
        long[] told = {0};
        Remux.Progress p = new Remux.Progress() {
            @Override public void on(int percent) {
                w.percent = percent;
                if (System.currentTimeMillis() - told[0] < 2000) return;
                told[0] = System.currentTimeMillis();
                String s = about(r.dir);
                if (s != null) ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(ONGOING, note(r.title, s, true));
            }
            @Override public boolean cancelled() { return w.cancelled; }
        };
        File in = r.parts("video").isEmpty() ? null : r.parts("video").get(0);
        if (in == null) throw new IOException("Enregistrement introuvable");
        if (!Remux.ready(r)) {
            w.step = "Préparation";
            in = Remux.mp4(r, p);
            w.percent = 0;
            w.began = System.currentTimeMillis();
        }
        long before = in.length();
        w.step = "Compression";
        Compressor.Source s = Compressor.look(in, before);
        Shrink.Option o = null;
        for (Shrink.Option x : s.options) if (x.width == w.width && x.height == w.height) o = x;
        if (o == null) throw new IOException("Le gain serait trop faible : original gardé");
        if (r.dir.getUsableSpace() < o.bytes * 13 / 10 + 200_000_000) throw new IOException("Il faut " + Text.size(o.bytes * 13 / 10 + 200_000_000) + " libres sur ce stockage");
        File part = new File(r.dir, Recording.PART), small = new File(r.dir, Recording.SMALL);
        // A video on screen needs the same chips: it goes first.
        Compressor.run(in, part, s, o, p, () -> PlayerActivity.playing != null);
        w.step = "Vérification";
        int d = Compressor.difference(in, part, s.ms);
        if (d > 30) throw new IOException("L'image obtenue est différente de l'original (écart " + d + ") : résultat supprimé");
        if (part.length() >= before) throw new IOException("Le résultat n'est pas plus petit : original gardé");
        if (!part.renameTo(small)) throw new IOException("Écriture impossible");
        return Text.size(before) + " → " + Text.size(small.length()) + (d < 0 ? ". Contrôle automatique impossible :" : ".") + " Regarde le résultat avant de le garder.";
    }

    @SuppressWarnings("deprecation")
    private Notification note(String title, String text, boolean ongoing) {
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, ongoing ? "compress" : "done") : new Notification.Builder(this);
        Intent open = new Intent(this, MainActivity.class).putExtra("recordings", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        b.setSmallIcon(R.drawable.ic_storage).setContentTitle(title).setContentText(text).setOngoing(ongoing).setAutoCancel(!ongoing)
                .setContentIntent(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        if (ongoing) b.addAction(R.drawable.ic_stop, "Annuler", PendingIntent.getService(this, 0, new Intent(this, CompressService.class).setAction(STOP), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        return b.build();
    }

    @Override public void onDestroy() {
        if (wake.isHeld()) wake.release();
        super.onDestroy();
    }
}
