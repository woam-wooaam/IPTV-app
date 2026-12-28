package fr.moniptv;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.widget.Toast;
import fr.moniptv.core.Channel;
import fr.moniptv.core.StreamRecorder;
import fr.moniptv.core.Text;
import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Keeps recordings running while the app is in the background. */
public final class RecordService extends Service {
    private static final String START = "start", STOP_ALL = "stop";
    private static final int ONGOING = 1;

    public static final class Job {
        public Recording info;
        public String url;
        StreamRecorder recorder;

        public long bytes() { return recorder.bytes(); }
        public long elapsedMs() { return recorder.elapsedMs(); }
        public int percent() { return recorder.percent(); }
    }

    /** Folder path to running job. Guarded by itself. */
    private static final Map<String, Job> JOBS = new LinkedHashMap<>();
    /** Called on the main thread when a recording starts or ends. */
    public static final List<Runnable> LISTENERS = new ArrayList<>();

    private PowerManager.WakeLock wake;
    private WifiManager.WifiLock wifi;
    private int nextNote = 100;

    public static boolean isActive(File dir) { synchronized (JOBS) { return JOBS.containsKey(dir.getPath()); } }
    public static boolean running() { synchronized (JOBS) { return !JOBS.isEmpty(); } }
    public static Job job(File dir) { synchronized (JOBS) { return JOBS.get(dir.getPath()); } }

    public static Job byUrl(String url) {
        synchronized (JOBS) {
            for (Job j : JOBS.values()) if (j.url.equals(url)) return j;
            return null;
        }
    }

    public static void stop(Job j) {
        App.IO.execute(j.recorder::stop);
    }

    /** minutes 0: until stopped. Returns a message to show. */
    public static String start(Context c, Channel ch, int minutes, File base) {
        if (byUrl(ch.url) != null) return "Déjà en cours d'enregistrement";
        Recording r = new Recording();
        r.title = ch.name;
        r.logo = ch.logo.isEmpty() ? ch.spareLogo : ch.logo;
        r.started = System.currentTimeMillis();
        r.state = Recording.RUNNING;
        r.dir = new File(base, new SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.ROOT).format(new Date()));
        if (!r.dir.mkdirs()) return "Impossible d'écrire sur ce stockage";
        Job j = new Job();
        j.info = r;
        j.url = ch.url;
        j.recorder = new StreamRecorder(ch.url, ch.userAgent, ch.referrer, ch.auth, r.dir, minutes * 60000L, Quality::recordingSpeed, Quality.recordingHeight());
        synchronized (JOBS) { JOBS.put(r.dir.getPath(), j); }
        try { r.save(); } catch (IOException e) {
            synchronized (JOBS) { JOBS.remove(r.dir.getPath()); }
            return "Impossible d'écrire sur ce stockage";
        }
        Intent i = new Intent(c, RecordService.class).setAction(START).putExtra("dir", r.dir.getPath());
        try {
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
        } catch (RuntimeException e) {
            synchronized (JOBS) { JOBS.remove(r.dir.getPath()); }
            r.delete();
            return "Android a refusé de lancer l'enregistrement";
        }
        changed();
        String wanted = Recording.wanted();
        return wanted.isEmpty() || wanted.equals(base.getPath()) ? "Enregistrement lancé" : "Support amovible absent : enregistrement dans la mémoire interne";
    }

    private static void changed() { for (Runnable r : new ArrayList<>(LISTENERS)) r.run(); }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager m = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            m.createNotificationChannel(new NotificationChannel("rec", "Enregistrements en cours", NotificationManager.IMPORTANCE_LOW));
            m.createNotificationChannel(new NotificationChannel("done", "Enregistrements terminés", NotificationManager.IMPORTANCE_DEFAULT));
        }
        wake = ((PowerManager) getSystemService(POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "moniptv:rec");
        wifi = ((WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE)).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "moniptv:rec");
        wake.setReferenceCounted(false);
        wifi.setReferenceCounted(false);
    }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        startForeground(ONGOING, ongoing());
        String action = i == null ? null : i.getAction();
        if (STOP_ALL.equals(action)) {
            List<Job> l;
            synchronized (JOBS) { l = new ArrayList<>(JOBS.values()); }
            for (Job j : l) stop(j);
        } else if (START.equals(action)) {
            Job j = job(new File(String.valueOf(i.getStringExtra("dir"))));
            if (j != null) begin(j);
        }
        boolean none;
        synchronized (JOBS) { none = JOBS.isEmpty(); }
        if (none) finish();
        return START_NOT_STICKY;
    }

    private void begin(Job j) {
        wake.acquire();
        wifi.acquire();
        new Thread(() -> {
            // Below the screen and the video, but not so low that a live stream falls behind.
            android.os.Process.setThreadPriority(5);
            j.recorder.run();
            Recording r = j.info;
            r.bytes = j.recorder.bytes();
            r.durationMs = j.recorder.percent() >= 0 ? 0 : j.recorder.elapsedMs();
            String e = j.recorder.error();
            r.error = e == null ? "" : e;
            r.state = r.bytes > 0 ? Recording.DONE : Recording.FAILED;
            try { r.save(); } catch (IOException ignored) { }
            App.UI.post(() -> ended(j));
        }, "recorder").start();
    }

    private void ended(Job j) {
        boolean none;
        synchronized (JOBS) {
            JOBS.remove(j.info.dir.getPath());
            none = JOBS.isEmpty();
        }
        Recording r = j.info;
        boolean failed = r.state.equals(Recording.FAILED);
        String title = failed ? "Enregistrement impossible" : "Enregistrement terminé";
        String text = r.title + (r.error.isEmpty() ? " · " + Text.size(r.bytes) : " · " + r.error);
        Toast.makeText(getApplicationContext(), title + "\n" + text, Toast.LENGTH_LONG).show();
        Notification.Builder b = builder("done").setContentTitle(title).setContentText(text).setContentIntent(open()).setAutoCancel(true);
        NotificationManager m = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        m.notify(nextNote++, b.build());
        if (none) finish(); else m.notify(ONGOING, ongoing());
        changed();
    }

    private void finish() {
        if (wake.isHeld()) wake.release();
        if (wifi.isHeld()) wifi.release();
        stopForeground(true);
        stopSelf();
    }

    @SuppressWarnings("deprecation")
    private Notification.Builder builder(String channel) {
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, channel) : new Notification.Builder(this);
        return b.setSmallIcon(R.drawable.ic_record).setColor(0xFFF0483E);
    }

    private PendingIntent open() {
        Intent i = new Intent(this, MainActivity.class).putExtra("recordings", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    @SuppressWarnings("deprecation")
    private Notification ongoing() {
        StringBuilder t = new StringBuilder();
        int n = 0;
        synchronized (JOBS) {
            for (Job j : JOBS.values()) { if (n++ > 0) t.append(", "); t.append(j.info.title); }
        }
        PendingIntent stop = PendingIntent.getService(this, 1, new Intent(this, RecordService.class).setAction(STOP_ALL), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return builder("rec").setContentTitle(n > 1 ? n + " enregistrements en cours" : "Enregistrement en cours").setContentText(t.toString())
                .setOngoing(true).setUsesChronometer(true).setContentIntent(open())
                .addAction(R.drawable.ic_stop, n > 1 ? "Tout arrêter" : "Arrêter", stop).build();
    }

    @Override public void onDestroy() {
        if (wake.isHeld()) wake.release();
        if (wifi.isHeld()) wifi.release();
        super.onDestroy();
    }
}
