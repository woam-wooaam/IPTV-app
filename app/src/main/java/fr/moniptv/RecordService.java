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
import fr.moniptv.core.DownloadQueue;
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
    private static final int ONGOING = 1, SEVERAL = 2;

    public static final class Job {
        public Recording info;
        public String url;
        StreamRecorder recorder;
        private Unfinished note = new Unfinished();
        /** queued: counts for the limit of downloads at the same time. */
        private volatile boolean film, queued, stopped;
        /** What the user asked for when stopping: nothing, KEEP or HOLD. */
        private volatile int after;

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

    /** After a stop: the film waits for the user, or goes back to the head of the queue. */
    private static final int KEEP = 1, HOLD = 2;

    private static final class Waiting implements DownloadQueue.Item {
        final Recording info;
        final Unfinished note;

        Waiting(Recording r, Unfinished u) { info = r; note = u; }

        @Override public String id() { return info.dir.getName(); }
        @Override public String url() { return note.url; }
        @Override public long order() { return note.order; }
        @Override public void order(long n) { note.order = n; }

        void save() throws IOException {
            info.save();
            note.save(note(id()));
        }
    }

    private static final DownloadQueue<Waiting> QUEUE = new DownloadQueue<>();
    /** The user started downloads by hand since the app was opened: mobile data are fine too. */
    private static volatile boolean anyNetwork;
    /** Downloads left from another time, while the device is on mobile data. */
    private static volatile boolean waitWifi;
    private static boolean loaded;
    /** The running service. Starting it again from the background may be refused, so the next film is given to it directly. */
    private static RecordService live;
    /** Films finished since the queue began. */
    private static int finished;

    /** Folder path to running job. Guarded by itself. */
    private static final Map<String, Job> JOBS = new LinkedHashMap<>();
    /** Called on the main thread when a recording starts or ends. */
    public static final List<Runnable> LISTENERS = new ArrayList<>();

    private PowerManager.WakeLock wake;
    private WifiManager.WifiLock wifi;
    private int nextNote = 100;

    /** Folders being written to, or waiting for their turn. */
    static java.util.Set<String> folders() {
        java.util.Set<String> s = new java.util.HashSet<>();
        synchronized (JOBS) { s.addAll(JOBS.keySet()); }
        for (Waiting w : QUEUE.list()) s.add(w.info.dir.getPath());
        return s;
    }

    public static boolean isActive(File dir) { synchronized (JOBS) { return JOBS.containsKey(dir.getPath()); } }
    public static boolean running() { synchronized (JOBS) { return !JOBS.isEmpty(); } }
    public static Job job(File dir) { synchronized (JOBS) { return JOBS.get(dir.getPath()); } }

    /** Any copy of a film. */
    static Job of(Channel c) {
        for (Channel o : fr.moniptv.core.Films.copies(c)) { Job j = byUrl(o.url); if (j != null) return j; }
        return null;
    }

    static boolean waits(Channel c) {
        for (Channel o : fr.moniptv.core.Films.copies(c)) if (queued(o.url) != null) return true;
        return false;
    }

    public static Job byUrl(String url) {
        synchronized (JOBS) {
            for (Job j : JOBS.values()) if (j.url.equals(url)) return j;
            return null;
        }
    }

    public static void stop(Job j) {
        j.stopped = true;
        j.recorder.stop();
    }

    /** This one only: the next in the queue takes its place. */
    public static void pause(Job j) {
        j.after = KEEP;
        j.recorder.stop();
    }

    // ---- Queue ----

    static int waiting() { return QUEUE.size(); }
    static boolean held() { return QUEUE.held() || waitWifi && films() == 0; }
    /** 1 for the next one, 0 when it is not waiting. */
    static int position(String id) { return QUEUE.position(id); }

    /** Name of the folder of a waiting film, or null. */
    static String queued(String url) {
        Waiting w = QUEUE.byUrl(url);
        return w == null ? null : w.id();
    }

    /** Downloads that count for the limit. */
    static int films() {
        int n = 0;
        synchronized (JOBS) { for (Job j : JOBS.values()) if (j.queued) n++; }
        return n;
    }

    private static void hold(boolean on) {
        QUEUE.hold(on);
        App.me.library.prefs().edit().putBoolean("queueHeld", on).apply();
    }

    /** Everything that can wait. The films that are running keep their place at the head. */
    static void pauseAll() {
        hold(true);
        List<Job> l;
        synchronized (JOBS) { l = new ArrayList<>(JOBS.values()); }
        for (Job j : l) if (j.canPause()) {
            j.after = HOLD;
            j.recorder.stop();
        }
        changed();
    }

    static void resumeQueue() {
        hold(false);
        anyNetwork = true;
        waitWifi = false;
        pump();
        if (films() == 0 && waiting() > 0) say("Pas de connexion : les téléchargements reprendront plus tard.");
    }

    static void downloadNext(String id) {
        Waiting w = QUEUE.remove(id);
        if (w == null) return;
        QUEUE.number(w, true, System.currentTimeMillis());
        QUEUE.add(w);
        save(w);
        changed();
    }

    /** What was already downloaded stays, on pause. */
    static void unqueue(String id) {
        Waiting w = QUEUE.remove(id);
        if (w == null) return;
        App.IO.execute(() -> {
            drop(w);
            App.UI.post(RecordService::changed);
        });
    }

    static void clearQueue() {
        List<Waiting> l = QUEUE.list();
        for (Waiting w : l) QUEUE.remove(w.id());
        App.IO.execute(() -> {
            for (Waiting w : l) drop(w);
            App.UI.post(RecordService::changed);
        });
    }

    private static void drop(Waiting w) {
        if (w.info.bytes == 0) { w.info.delete(); return; }
        w.info.state = Recording.PAUSED;
        w.info.error = "";
        w.note.auto = false;
        try { w.save(); } catch (IOException ignored) { }
        PAUSED.put(w.note.url, w.id());
    }

    private static void save(Waiting w) { App.IO.execute(() -> { try { w.save(); } catch (IOException ignored) { } }); }

    private static boolean connected(boolean free) {
        ConnectivityManager m = (ConnectivityManager) App.me.getSystemService(CONNECTIVITY_SERVICE);
        NetworkInfo net = m.getActiveNetworkInfo();
        return net != null && net.isConnected() && (!free || !m.isActiveNetworkMetered());
    }

    /** Starts what there is room for. Main thread. */
    static void pump() {
        while (!waitWifi && connected(false)) {
            Waiting w = QUEUE.next(films(), Quality.downloads());
            if (w == null) break;
            Unfinished u = w.note;
            Recording r = w.info;
            Job j = new Job();
            j.info = r;
            j.url = u.url;
            j.film = j.queued = true;
            j.note = u;
            j.recorder = new StreamRecorder(u.url, u.userAgent, u.referrer, u.auth, r.dir, u.maxMs, Quality::recordingSpeed, u.maxHeight);
            j.recorder.resume(u, r.bytes, r.durationMs);
            j.recorder.limit(Places.limit(r.dir));
            boolean clean = u.clean;
            u.clean = false;
            u.auto = true;
            String problem = launch(App.me, j);
            if (problem == null) continue;
            u.clean = clean;
            QUEUE.add(w);
            say(problem);
            break;
        }
        if (live != null) live.refresh();
        changed();
    }

    /** Adds films or episodes at the end. Reads and writes the disk: not on the main thread. */
    static void download(List<Channel> l, File base) {
        List<Waiting> added = new ArrayList<>();
        String problem = null, list = App.me.library.activeList();
        long now = System.currentTimeMillis();
        for (Channel c : l) {
            if (byUrl(c.url) != null || queued(c.url) != null) continue;
            String old = PAUSED.get(c.url);
            Waiting w = null;
            if (old != null) {
                Recording r = Recording.byId(App.me, old);
                Unfinished u = Unfinished.read(note(old));
                if (r != null && u != null) w = new Waiting(checked(r), u);
            }
            if (w == null) {
                Recording r = create(c, base, now - added.size()); // the first episode stands first in the list
                if (r == null) { problem = "Impossible d'écrire sur ce stockage"; break; }
                Unfinished u = new Unfinished();
                u.line(c, list);
                u.maxHeight = Quality.recordingHeight();
                u.clean = true;
                w = new Waiting(r, u);
            }
            w.info.state = Recording.QUEUED;
            w.info.error = "";
            w.note.tries = 0;
            QUEUE.number(w, false, now);
            w.note.order += added.size();
            try { w.save(); } catch (IOException e) {
                if (old == null) w.info.delete();
                problem = "Impossible d'écrire sur ce stockage";
                break;
            }
            added.add(w);
        }
        String error = problem;
        App.UI.post(() -> {
            for (Waiting w : added) {
                PAUSED.remove(w.note.url);
                QUEUE.add(w);
            }
            if (added.isEmpty()) { say(error == null ? "Déjà en cours ou dans la file d'attente" : error); return; }
            hold(false);
            anyNetwork = true;
            waitWifi = false;
            pump();
            Waiting last = added.get(added.size() - 1);
            int before = QUEUE.position(last.id()) - 1 + films();
            String s = added.size() > 1 ? added.size() + " téléchargements ajoutés" : before < 0 || QUEUE.position(last.id()) == 0 ? "Téléchargement lancé" : "Ajouté à la file d'attente, " + (before > 1 ? before + " avant lui" : "1 avant lui");
            if (!connected(false)) s = "Pas de connexion : téléchargement en attente";
            String wanted = Recording.wanted();
            say(s + (error != null ? "\n" + error : wanted.isEmpty() || wanted.equals(base.getPath()) ? "" : "\nSupport amovible absent : mémoire interne utilisée"));
        });
    }

    /** Null when the folder cannot be made. */
    private static Recording create(Channel ch, File base, long time) {
        Recording r = new Recording();
        // The name of a film usually says which one it is.
        r.title = ch.version == null || ch.type == Channel.MOVIE && !ch.twin ? ch.name : ch.name + " [" + ch.version + "]";
        r.type = ch.type;
        r.country = ch.country();
        r.version = ch.version == null ? "" : ch.version;
        r.source = Recorded.source(ch.url);
        r.logo = ch.logo.isEmpty() ? ch.spareLogo : ch.logo;
        r.started = time;
        for (long t = time; t < time + 5000; t++) {
            r.dir = new File(base, new SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.ROOT).format(new Date(t)));
            if (!r.dir.exists()) return r.dir.mkdirs() ? r : null;
        }
        return null;
    }

    /** Points the downloads that are not finished to the addresses of a new version of the playlist. */
    static void follow(List<Channel> channels, String list, boolean only) {
        File[] files = note("x").getParentFile().listFiles();
        if (files == null) return;
        List<Unfinished> l = new ArrayList<>();
        List<String> ids = new ArrayList<>(), before = new ArrayList<>();
        for (File f : files) {
            Unfinished u = f.getName().endsWith(".properties") ? Unfinished.read(f) : null;
            if (u == null) continue;
            l.add(u);
            ids.add(f.getName().substring(0, f.getName().length() - 11));
            before.add(u.url);
        }
        if (!Unfinished.follow(l, channels, list, only)) return;
        for (int i = 0; i < l.size(); i++) {
            Unfinished u = l.get(i);
            String id = ids.get(i);
            boolean running = false;
            synchronized (JOBS) { for (Job j : JOBS.values()) running |= j.info.dir.getName().equals(id); }
            if (running) continue; // it works: its address is still good
            for (Waiting w : QUEUE.list()) if (w.id().equals(id)) {
                w.note.url = u.url;
                w.note.name = u.name;
                w.note.list = u.list;
                w.note.country = u.country;
                w.note.type = u.type;
                u = w.note;
            }
            try { u.save(note(id)); } catch (IOException e) { continue; }
            if (id.equals(PAUSED.get(before.get(i)))) {
                PAUSED.remove(before.get(i));
                PAUSED.put(u.url, id);
            }
        }
    }

    /** Address to folder name, for the films that wait to be taken up again. */
    private static final Map<String, String> PAUSED = new ConcurrentHashMap<>();

    /** In the app's own folder: it holds the address, thus often the login. */
    static File note(String id) { return new File(new File(App.me.getFilesDir(), "resume"), id + ".properties"); }

    public static boolean isPaused(String url) { return PAUSED.containsKey(url); }

    static void forget(String id) {
        note(id).delete();
        PAUSED.values().remove(id);
        QUEUE.remove(id);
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

    /** Finds the queue again, and takes up the films that a cut, a crash or a shutdown stopped. Reads the disk. */
    static synchronized void resumeAll() {
        if (!loaded) {
            loaded = true;
            QUEUE.hold(App.me.library.prefs().getBoolean("queueHeld", false));
        }
        File[] notes = note("x").getParentFile().listFiles();
        if (notes == null) return;
        boolean free = connected(!anyNetwork);
        List<Waiting> found = new ArrayList<>();
        for (File f : notes) {
            Unfinished u = f.getName().endsWith(".properties") ? Unfinished.read(f) : null;
            if (u == null) continue;
            String id = f.getName().substring(0, f.getName().length() - 11);
            if (QUEUE.position(id) > 0) continue;
            Recording r = Recording.byId(App.me, id);
            if (r == null) { PAUSED.put(u.url, id); continue; } // its drive is not there
            if (isActive(r.dir)) continue;
            if (r.state.equals(Recording.DONE) || r.state.equals(Recording.FAILED)) { f.delete(); continue; }
            r = checked(r);
            if (r.state.equals(Recording.RUNNING)) continue;
            Waiting w = new Waiting(r, u);
            if (!r.queued()) {
                // Never loop on a film that fails or that crashes the app.
                if (r.bytes > u.at + 20_000_000) u.tries = 0;
                if (!u.auto || !free || u.tries >= 3) { PAUSED.put(u.url, id); continue; }
                u.tries++;
                u.at = r.bytes;
                r.state = Recording.QUEUED;
                if (u.order == 0) QUEUE.number(w, true, System.currentTimeMillis()); // otherwise it keeps its place, ahead of those that followed
                try { w.save(); } catch (IOException e) { continue; }
            }
            found.add(w);
        }
        App.UI.post(() -> {
            for (Waiting w : found) if (!isActive(w.info.dir) && QUEUE.add(w)) PAUSED.remove(w.note.url);
            if (films() == 0) waitWifi = !free && waiting() > 0;
            pump();
        });
    }

    /** By hand: right after what is running. */
    static void resume(String id) {
        App.IO.execute(() -> {
            Recording r = Recording.byId(App.me, id);
            Unfinished u = Unfinished.read(note(id));
            if (r == null || u == null) {
                say(r == null ? "Support amovible absent : rebranche-le pour reprendre." : "Ce téléchargement ne peut plus être repris.");
                return;
            }
            r = checked(r);
            if (r.state.equals(Recording.RUNNING)) return;
            if (r.source.isEmpty()) r.source = Recorded.source(u.url);
            u.tries = 0;
            r.state = Recording.QUEUED;
            r.error = "";
            Waiting w = new Waiting(r, u);
            QUEUE.number(w, true, System.currentTimeMillis());
            try { w.save(); } catch (IOException e) { say("Impossible d'écrire sur ce stockage"); return; }
            App.UI.post(() -> {
                PAUSED.remove(u.url);
                QUEUE.add(w);
                resumeQueue();
                if (QUEUE.position(id) > 0 && films() > 0) say("Reprendra après le téléchargement en cours");
            });
        });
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
            if (live != null) live.begin(j);
            else {
                Intent i = new Intent(c, RecordService.class).setAction(START).putExtra("dir", path);
                if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
            }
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

    /** A live channel: starts at once, whatever the queue holds. minutes 0: until stopped. Returns a message to show. */
    public static String start(Context c, Channel ch, int minutes, File base) {
        if (byUrl(ch.url) != null) return "Déjà en cours d'enregistrement";
        String waiting = PAUSED.get(ch.url);
        if (waiting != null) {
            resume(waiting);
            return "Reprise du téléchargement…";
        }
        Recording r = create(ch, base, System.currentTimeMillis());
        if (r == null) return "Impossible d'écrire sur ce stockage";
        Job j = new Job();
        j.info = r;
        j.url = ch.url;
        j.note.line(ch, App.me.library.activeList());
        j.note.maxMs = minutes * 60000L;
        j.note.maxHeight = Quality.recordingHeight();
        j.recorder = new StreamRecorder(ch.url, ch.userAgent, ch.referrer, ch.auth, r.dir, j.note.maxMs, Quality::recordingSpeed, j.note.maxHeight);
        j.recorder.limit(Places.limit(r.dir));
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
        live = this;
        String action = i == null ? null : i.getAction();
        if (STOP_ALL.equals(action)) {
            List<Job> l;
            synchronized (JOBS) { l = new ArrayList<>(JOBS.values()); }
            for (Job j : l) if (!j.canPause()) stop(j);
        } else if (PAUSE_ALL.equals(action)) {
            pauseAll();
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
                    refresh();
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
            boolean broken = j.recorder.isDriveError() && !j.stopped;
            boolean rest = j.film && !j.recorder.isComplete() && !j.recorder.isFatal() && !j.stopped && (j.after != 0 || e != null);
            boolean back = rest && (j.after == HOLD || broken);
            if (rest) {
                j.note.clean = j.recorder.isClean();
                j.note.auto = j.after != KEEP;
                if (back) QUEUE.number(new Waiting(r, j.note), true, System.currentTimeMillis());
                try { j.note.save(note(r.dir.getName())); } catch (IOException x) { rest = back = false; }
            }
            r.state = back ? Recording.QUEUED : rest ? Recording.PAUSED : r.bytes > 0 ? Recording.DONE : Recording.FAILED;
            try { r.save(); } catch (IOException ignored) { }
            if (!rest) forget(r.dir.getName()); else if (!back) PAUSED.put(j.url, r.dir.getName());
            if (j.stopped && r.bytes == 0) r.delete();
            App.UI.post(() -> ended(j));
        }, "recorder").start();
    }

    private void ended(Job j) {
        synchronized (JOBS) { JOBS.remove(j.info.dir.getPath()); }
        Recording r = j.info;
        boolean failed = r.state.equals(Recording.FAILED), broken = r.queued() && j.after != HOLD;
        if (r.queued()) QUEUE.add(new Waiting(r, j.note));
        if (broken) hold(true); // drive full or gone: the next ones would fail too
        pump();
        boolean none;
        synchronized (JOBS) { none = JOBS.isEmpty(); }

        boolean done = !failed && !r.paused();
        if (done && j.queued) finished++;
        String title = j.stopped && r.bytes == 0 ? "Téléchargement annulé" : failed ? "Enregistrement impossible" : done ? "Enregistrement terminé" : broken ? "Téléchargements en pause" : j.after != 0 ? "En pause" + (r.percent >= 0 ? " à " + r.percent + " %" : "") : "Téléchargement interrompu, à reprendre";
        String text = r.title + (r.error.isEmpty() ? " · " + Text.size(r.bytes) : " · " + r.error);
        boolean series = j.queued && done && (waiting() > 0 || films() > 0 || finished > 1);
        // During a season, no message over the video for each episode: one notification that counts.
        if (!series) Toast.makeText(getApplicationContext(), title + "\n" + text, Toast.LENGTH_LONG).show();
        NotificationManager m = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (series) {
            int left = waiting() + films();
            title = finished + (finished > 1 ? " téléchargements terminés" : " téléchargement terminé") + (left > 0 ? ", reste " + left : "");
        }
        Notification.Builder b = builder("done").setContentTitle(title).setContentText(text).setContentIntent(open()).setAutoCancel(true);
        if (series) b.setOnlyAlertOnce(true);
        if (j.after == 0 && !(j.stopped && r.bytes == 0)) m.notify(series ? SEVERAL : nextNote++, b.build());
        if (waiting() == 0 && films() == 0) finished = 0;
        if (none) finish();
    }

    /** The permanent notification follows what is running. */
    private void refresh() { if (running()) ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(ONGOING, ongoing()); }

    private void finish() {
        live = null;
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
        boolean film = false, channel = false;
        synchronized (JOBS) {
            for (Job j : JOBS.values()) { film |= j.canPause(); channel |= !j.canPause(); if (n++ > 0) t.append(", "); t.append(j.info.title); }
        }
        if (waiting() > 0) t.append(" · ").append(waiting()).append(" en attente");
        Notification.Builder b = builder("rec").setContentTitle(n > 1 ? n + " enregistrements en cours" : "Enregistrement en cours").setContentText(t.toString())
                .setOngoing(true).setUsesChronometer(true).setContentIntent(open());
        if (film) b.addAction(R.drawable.ic_pause, channel || n + waiting() > 1 ? "Téléchargements en pause" : "Pause", action(2, PAUSE_ALL));
        if (channel) b.addAction(R.drawable.ic_stop, film ? "Arrêter le direct" : "Arrêter", action(1, STOP_ALL));
        return b.build();
    }

    private PendingIntent action(int code, String action) {
        return PendingIntent.getService(this, code, new Intent(this, RecordService.class).setAction(action), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    @Override public void onDestroy() {
        if (live == this) live = null;
        if (wake.isHeld()) wake.release();
        if (wifi.isHeld()) wifi.release();
        super.onDestroy();
    }
}
