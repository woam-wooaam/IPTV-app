package fr.moniptv;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.Application;
import android.app.ApplicationExitInfo;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class App extends Application {
    public static App me;
    public static final Handler UI = new Handler(Looper.getMainLooper());
    public static final ExecutorService IO = Executors.newCachedThreadPool();
    /** Filtering: one at a time, in order. */
    public static final ExecutorService FILTER = Executors.newSingleThreadExecutor();
    /** Long work nobody is waiting for: gets only the processor time the screen and the video leave. */
    public static final ExecutorService SLOW = Executors.newSingleThreadExecutor(r -> new Thread(() -> {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
        r.run();
    }, "slow"));

    public Library library;

    @Override public void onCreate() {
        super.onCreate();
        me = this;
        Thread.UncaughtExceptionHandler before = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            if (library != null) try { Images.release(); } catch (Throwable ignored) { } // writing needs memory
            try (PrintWriter w = new PrintWriter(new FileOutputStream(crashFile()))) {
                w.println("Mon IPTV " + Updater.installed(this).versionName + ", Android " + android.os.Build.VERSION.RELEASE + " (API " + android.os.Build.VERSION.SDK_INT + "), "
                        + android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL);
                w.println("Écran : " + state().getString("doing", "") + ", mémoire " + memory());
                e.printStackTrace(w);
            } catch (Throwable ignored) { }
            if (before != null) before.uncaughtException(t, e);
        });
        String end = crashFile().exists() ? null : suddenEnd();
        if (end == null) end = carryOver();
        if (end != null) try (PrintWriter w = new PrintWriter(new FileOutputStream(crashFile()))) { w.println(end); } catch (java.io.IOException ignored) { }
        watchScreens();
        library = new Library(this);
        com.google.android.exoplayer2.ext.ffmpeg.FfmpegLibrary.setLibraries("ffmpeg");
        NativeGuard.start();
    }

    /** Small file apart: what is on screen, written at once so that it survives a sudden end. */
    static SharedPreferences state() { return me.getSharedPreferences("state", MODE_PRIVATE); }

    private static final StringBuilder STEPS = new StringBuilder();

    /** What the player has just done: the end of this list tells where a crash happened. Main thread. */
    static void step(String s) {
        STEPS.append(STEPS.length() > 0 ? " > " : "").append(s);
        if (STEPS.length() > 300) STEPS.delete(0, STEPS.length() - 300);
        state().edit().putString("steps", STEPS.toString()).commit();
    }

    static String memory() {
        Runtime r = Runtime.getRuntime();
        return (r.totalMemory() - r.freeMemory()) / 1_000_000 + " Mo sur " + r.maxMemory() / 1_000_000;
    }

    private void watchScreens() {
        registerActivityLifecycleCallbacks(new ActivityLifecycleCallbacks() {
            private int shown;
            @Override public void onActivityStarted(Activity a) {
                shown++;
                if (a instanceof PlayerActivity) STEPS.setLength(0);
                state().edit().putString("doing", a.getClass().getSimpleName()).putInt("version", Updater.installed(me).versionCode).commit();
            }
            @Override public void onActivityStopped(Activity a) {
                if (--shown > 0) return;
                state().edit().remove("doing").commit();
                TvLink.screen(null);
            }
            @Override public void onActivityCreated(Activity a, Bundle b) { }
            @Override public void onActivityResumed(Activity a) { TvLink.screen(a); }
            @Override public void onActivityPaused(Activity a) { }
            @Override public void onActivitySaveInstanceState(Activity a, Bundle b) { }
            @Override public void onActivityDestroyed(Activity a) { }
        });
    }

    /** Null when the last run ended normally. Covers ends that Java does not see: native errors, lack of memory, freezes. */
    private String suddenEnd() {
        String doing = state().getString("doing", ""), report = NativeGuard.take();
        int version = state().getInt("version", 0);
        state().edit().remove("doing").commit();
        if (doing.isEmpty() || version != Updater.installed(this).versionCode) return null; // an update also stops the app
        String why = "raison inconnue";
        boolean crashed = !report.isEmpty();
        if (Build.VERSION.SDK_INT >= 30) {
            List<ApplicationExitInfo> l = ((ActivityManager) getSystemService(ACTIVITY_SERVICE)).getHistoricalProcessExitReasons(null, 0, 1);
            if (l.isEmpty()) return null;
            ApplicationExitInfo i = l.get(0);
            String[] names = {"inconnue", "fin volontaire", "arrêtée par le système", "mémoire insuffisante", "erreur Java", "erreur native", "application figée", "échec au démarrage", "autorisation modifiée", "trop de ressources utilisées", "arrêtée par l'utilisateur"};
            int r = i.getReason();
            if (r == 1 || r == 8 || r == 10 || r == 11) return null;
            crashed |= r == 5;
            why = (r < names.length ? names[r] : "code " + r) + (i.getDescription() == null ? "" : " (" + i.getDescription() + ")") + ", " + i.getPss() / 1000 + " Mo utilisés";
        }
        if (crashed) {
            String trace = NativeGuard.trace();
            if (!trace.isEmpty()) report = (report.isEmpty() ? "" : report.split("\n")[0] + "\n") + trace + (report.contains("libffmpeg.so") && !trace.contains("libffmpeg.so") ? "\nlibffmpeg.so" : "");
        }
        if (crashed && doing.equals("PlayerActivity")) {
            report = "Étapes : " + state().getString("steps", "aucune") + "\n" + report;
            NativeGuard.avoid(report);
            report += "\n\nMode de secours activé pour le lecteur : réessaie la vidéo.";
        }
        return "Mon IPTV " + Updater.installed(this).versionName + ", " + Build.MODEL + ", API " + Build.VERSION.SDK_INT + "\nÉcran : " + doing + "\nRaison : " + why + (report.isEmpty() ? "" : "\n" + report.trim());
    }

    /** Version 1.7.3 crashed in the player on this device: start with the fallback display, and show what the system log still says. */
    private String carryOver() {
        if (state().getInt(NativeGuard.PICTURE, 0) != 12 || Updater.installed(this).versionCode == 12) return null;
        String trace = NativeGuard.trace();
        NativeGuard.avoid(trace);
        return trace.isEmpty() ? null : "Plantage de la version 1.7.3, retrouvé dans le journal de l'appareil (" + Build.MODEL + ", API " + Build.VERSION.SDK_INT + ")\n" + trace
                + "\n\nAffichage de secours activé : essaie une vidéo.";
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_RUNNING_LOW) Images.release();
    }

    public File crashFile() { return new File(getFilesDir(), "crash.txt"); }
}
