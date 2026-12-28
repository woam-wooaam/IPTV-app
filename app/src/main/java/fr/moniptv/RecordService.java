package fr.moniptv;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.widget.Toast;
import fr.moniptv.core.Channel;
import fr.moniptv.core.StreamRecorder;
import fr.moniptv.core.Text;
import fr.moniptv.core.Unfinished;
import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Keeps recordings running while the app is in the background. */
public final class RecordService extends Service {
    private static final String START = "start", STOP_ALL = "stop", PAUSE_ALL = "pause";
    private static final int ONGOING = 1;

    public static final class Job {
        public Recording info;
        public String url;
        StreamRecorder recorder;
        private final Unfinished note = new Unfinished();
        private volatile boolean film, pausing;

        /** True for a film: the server can send the rest later. A live stream cannot wait. */
        public boolean canPause() { return film; }
        /** One line: how far it is. */
        public String about() {
            return (recorder.isWaiting() ? "En attente de connexion" : "En cours") + " · " + (percent() >= 0 ? percent() + " %" : Text.clock(elapsedMs())) + " · " + Text.size(bytes());
        }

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

    public static void stop(Job j) { j.recorder.stop(); }

    public static void pause(Job j) {
        j.pausing = true;
        j.recorder.stop();
    }

    /** Address to folder name, for the films that wait to be taken up again. */
    private static final Map<String, String> PAUSED = new ConcurrentHashMap<>();

    /** In the app's own folder: it holds the address, thus often the login. */
    static File note(String id) { return new File(new File(App.me.getFilesDir(), "resume"), id + ".properties"); }

    public static boolean isPaused(String url) { return PAUSED.containsKey(url); }

    static void forget(String id) {
        note(id).delete();
        PAUSED.values().remove(id);
    }

    /** For a recording marked as running: closes it when nothing is writing to it any more. */
    static Recording checked(Recording r) {
        synchronized (JOBS) {
            if (JOBS.containsKey(r.dir.getPath())) return r;
            Recording now = Recording.read(r.dir); // it may just have ended
            if (now == null) return r;
            if (now.state.equals(Recording.RUNNING)) now.repair();
            return now;
        }
    }

    /** Takes up the films that a cut, a crash or a shutdown stopped. Reads the disk. */
    static void resumeAll() {
        File[] notes = note("x").getParentFile().listFiles();
        if (notes == null) return;
        ConnectivityManager m = (ConnectivityManager) App.me.getSystemService(CONNECTIVITY_SERVICE);
        NetworkInfo net = m.getActiveNetworkInfo();
        boolean free = net != null && net.isConnected() && !m.isActiveNetworkMetered();
        for (File f : notes) {
            Unfinished u = f.getName().endsWith(".properties") ? Unfinished.read(f) : null;
            if (u == null) continue;
            String id = f.getName().substring(0, f.getName().length() - 11);
            Recording r = Recording.byId(App.me, id);
            if (r != null && isActive(r.dir)) continue;
            if (r != null && (r.state.equals(Recording.DONE) || r.state.equals(Recording.FAILED))) { f.delete(); continue; }
            PAUSED.put(u.url, id);
            if (r != null && u.auto && free) resume(id, true);
        }
        App.UI.post(RecordService::changed);
    }

    /** auto: started by the app itself, which stays silent when it cannot. */
    static void resume(String id, boolean auto) {
        App.IO.execute(() -> {
            Recording r = Recording.byId(App.me, id);
            Unfinished u = Unfinished.read(note(id));
            if (r == null || u == null) {
                if (!auto) say(r == null ? "Support amovible absent : rebranche-le pour reprendre." : "Ce téléchargement ne peut plus être repris.");
                return;
            }
            r = checked(r);
            if (auto) {
                // Never loop on a film that fails or that crashes the app.
                if (r.bytes > u.at + 20_000_000) u.tries = 0;
                if (u.tries >= 3) return;
                u.tries++;
                u.at = r.bytes;
            } else u.tries = 0;
            if (r.source.isEmpty()) r.source = Recorded.source(u.url);
            Job j = new Job();
            j.info = r;
            j.url = u.url;
            j.film = true;
            copy(u, j.note);
            j.recorder = new StreamRecorder(u.url, u.userAgent, u.referrer, u.auth, r.dir, u.maxMs, Quality::recordingSpeed, u.maxHeight);
            j.recorder.resume(u, r.bytes, r.durationMs);
            j.note.clean = false;
            j.note.auto = true;
            String title = r.title;
            App.UI.post(() -> {
                String problem = launch(App.me, j);
                if (problem == null) say("Téléchargement repris : " + title); else if (!auto) say(problem);
            });
        });
    }

    private static void copy(Unfinished from, Unfinished to) {
        to.url = from.url;
        to.userAgent = from.userAgent;
        to.referrer = from.referrer;
        to.auth = from.auth;
        to.expected = from.expected;
        to.totalMs = from.totalMs;
        to.maxMs = from.maxMs;
        to.maxHeight = from.maxHeight;
        to.tries = from.tries;
        to.at = from.at;
    }

    private static void say(String s) { App.UI.post(() -> Toast.makeText(App.me, s, Toast.LENGTH_LONG).show()); }

    /** Null when all went well. */
    private static String launch(Context c, Job j) {
        Recording r = j.info;
        String path = r.dir.getPath(), before = r.state;
        synchronized (JOBS) {
            if (JOBS.containsKey(path)) return "Déjà en cours d'enregistrement";
            JOBS.put(path, j);
        }
        String problem = "Impossible d'écrire sur ce stockage";
        try {
            r.state = Recording.RUNNING;
            r.save();
            if (j.film) j.note.save(note(r.dir.getName()));
            problem = "Android a refusé de lancer l'enregistrement";
            Intent i = new Intent(c, RecordService.class).setAction(START).putExtra("dir", path);
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
        } catch (IOException | RuntimeException e) {
            r.state = before;
            try { r.save(); } catch (IOException ignored) { }
            synchronized (JOBS) { JOBS.remove(path); }
            return problem;
        }
        PAUSED.remove(j.url);
        changed();
        return null;
    }

    /** minutes 0: until stopped. Returns a message to show. */
    public static String start(Context c, Channel ch, int minutes, File base) {
        if (byUrl(ch.url) != null) return "Déjà en cours d'enregistrement";
        String waiting = PAUSED.get(ch.url);
        if (waiting != null) {
            resume(waiting, false);
            return "Reprise du téléchargement…";
        }
        Recording r = new Recording();
        r.title = ch.version == null ? ch.name : ch.name + " [" + ch.version + "]";
        r.type = ch.type;
        r.country = ch.country();
        r.version = ch.version == null ? "" : ch.version;
        r.source = Recorded.source(ch.url);
        r.logo = ch.logo.isEmpty() ? ch.spareLogo : ch.logo;
        r.started = System.currentTimeMillis();
        r.dir = new File(base, new SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.ROOT).format(new Date()));
        if (!r.dir.mkdirs()) return "Impossible d'écrire sur ce stockage";
        Job j = new Job();
        j.info = r;
        j.url = j.note.url = ch.url;
        j.note.userAgent = ch.userAgent;
        j.note.referrer = ch.referrer;
        j.note.auth = ch.auth;
        j.note.maxMs = minutes * 60000L;
        j.note.maxHeight = Quality.recordingHeight();
        j.recorder = new StreamRecorder(ch.url, ch.userAgent, ch.referrer, ch.auth, r.dir, j.note.maxMs, Quality::recordingSpeed, j.note.maxHeight);
        String problem = launch(c, j);
        if (problem != null) {
            r.delete();
            return problem;
        }
        String wanted = Recording.wanted();
        return wanted.isEmpty() || wanted.equals(base.getPath()) ? "Enregistrement lancé" : "Support amovible absent : enregistrement dans la mémoire interne";
    }

    static void changed() {
        tell();
        Recorded.refresh();
    }

    static void tell() { for (Runnable r : new ArrayList<>(LISTENERS)) r.run(); }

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
        } else if (PAUSE_ALL.equals(action)) {
            List<Job> l;
            synchronized (JOBS) { l = new ArrayList<>(JOBS.values()); }
            for (Job j : l) if (j.canPause()) pause(j);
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
            j.recorder.onKnown(() -> {
                j.note.expected = j.recorder.expected();
                j.note.totalMs = j.recorder.totalMs();
                try { j.note.save(note(j.info.dir.getName())); } catch (IOException e) { return; }
                j.film = true;
                App.UI.post(() -> {
                    if (isActive(j.info.dir)) ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(ONGOING, ongoing());
                    changed();
                });
            });
            j.recorder.run();
            Recording r = j.info;
            r.bytes = j.recorder.bytes();
            r.durationMs = j.recorder.durationMs();
            r.percent = j.recorder.percent();
            String e = j.recorder.error();
            r.error = e == null ? "" : e;
            boolean rest = j.film && !j.recorder.isComplete() && !j.recorder.isFatal() && (j.pausing || e != null);
            if (rest) {
                j.note.clean = j.recorder.isClean();
                j.note.auto = !j.pausing;
                try { j.note.save(note(r.dir.getName())); } catch (IOException x) { rest = false; }
            }
            r.state = rest ? Recording.PAUSED : r.bytes > 0 ? Recording.DONE : Recording.FAILED;
            try { r.save(); } catch (IOException ignored) { }
            if (rest) PAUSED.put(j.url, r.dir.getName()); else forget(r.dir.getName());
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
        String title = failed ? "Enregistrement impossible" : !r.paused() ? "Enregistrement terminé" : j.pausing ? "En pause" + (r.percent >= 0 ? " à " + r.percent + " %" : "") : "Téléchargement interrompu, à reprendre";
        String text = r.title + (r.error.isEmpty() ? " · " + Text.size(r.bytes) : " · " + r.error);
        Toast.makeText(getApplicationContext(), title + "\n" + text, Toast.LENGTH_LONG).show();
        Notification.Builder b = builder("done").setContentTitle(title).setContentText(text).setContentIntent(open()).setAutoCancel(true);
        NotificationManager m = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (!r.paused() || !j.pausing) m.notify(nextNote++, b.build());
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
        boolean film = false;
        synchronized (JOBS) {
            for (Job j : JOBS.values()) { film |= j.canPause(); if (n++ > 0) t.append(", "); t.append(j.info.title); }
        }
        Notification.Builder b = builder("rec").setContentTitle(n > 1 ? n + " enregistrements en cours" : "Enregistrement en cours").setContentText(t.toString())
                .setOngoing(true).setUsesChronometer(true).setContentIntent(open());
        if (film) b.addAction(R.drawable.ic_pause, "Pause", action(2, PAUSE_ALL));
        return b.addAction(R.drawable.ic_stop, n > 1 ? "Tout arrêter" : "Arrêter", action(1, STOP_ALL)).build();
    }

    private PendingIntent action(int code, String action) {
        return PendingIntent.getService(this, code, new Intent(this, RecordService.class).setAction(action), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    @Override public void onDestroy() {
        if (wake.isHeld()) wake.release();
        if (wifi.isHeld()) wifi.release();
        super.onDestroy();
    }
}
