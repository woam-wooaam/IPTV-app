package fr.moniptv;
import java.util.*;
import java.util.concurrent.*;
/** Stands for the real App: one thread plays the main thread. */
public class App extends android.content.Context {
    public static App me;
    public static final ExecutorService IO = Executors.newCachedThreadPool(r -> { Thread t = new Thread(r); t.setDaemon(true); return t; });
    static final ScheduledExecutorService MAIN = Executors.newSingleThreadScheduledExecutor(r -> { Thread t = new Thread(r, "main-thread"); t.setDaemon(true); return t; });
    public static final class Main { public void post(Runnable r) { MAIN.execute(() -> { try { r.run(); } catch (Throwable e) { e.printStackTrace(); errors.add(String.valueOf(e)); } }); } }
    public static final Main UI = new Main();
    public static final List<String> toasts = new CopyOnWriteArrayList<>(), notes = new CopyOnWriteArrayList<>(), errors = new CopyOnWriteArrayList<>();
    public static volatile String foreground;
    /** As when Android refuses to start a service from the background. */
    public static volatile boolean refuse;
    public final Library library = new Library();
    public java.io.File files;
    static RecordService service;
    static CompressService compress;
    public static class Library {
        final android.content.SharedPreferences prefs = new android.content.SharedPreferences();
        public android.content.SharedPreferences prefs() { return prefs; }
        public final fr.moniptv.core.History history = new fr.moniptv.core.History(new java.io.File("/nonexistent"));
        String activeList() { return "A"; }
        public volatile java.util.List<fr.moniptv.core.Channel> shows = new java.util.ArrayList<>();
        public final java.util.concurrent.atomic.AtomicInteger told = new java.util.concurrent.atomic.AtomicInteger();
        public volatile java.util.List<fr.moniptv.core.Channel> films = new java.util.ArrayList<>();
        public volatile boolean filed;
        void filed(java.util.List<fr.moniptv.core.Channel> of, java.util.List<fr.moniptv.core.Channel> l) { if (l != null) films = l; filed = true; }
        void classified() { told.incrementAndGet(); }
    }
    public java.io.File getFilesDir() { return files; }
    public static Object service(String s) { return s.equals("n") ? new android.app.NotificationManager() : s.equals("p") ? new android.os.PowerManager() : s.equals("w") ? new android.net.wifi.WifiManager() : new android.net.ConnectivityManager(); }
    public static void start(android.content.Intent i) {
        if (refuse) throw new IllegalStateException("startForegroundService() not allowed");
        if (i.target == CompressService.class) {
            UI.post(() -> { if (compress == null) { compress = new CompressService(); compress.onCreate(); } compress.onStartCommand(i, 0, 0); });
            return;
        }
        UI.post(() -> { if (service == null) { service = new RecordService(); service.onCreate(); } service.onStartCommand(i, 0, 0); });
    }
    public static void stopped(android.app.Service s) { UI.post(() -> { if (compress == s) { compress = null; ((CompressService) s).onDestroy(); return; } if (service == s && !RecordService.running()) { service = null; ((RecordService) s).onDestroy(); } }); }
}
