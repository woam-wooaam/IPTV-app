package fr.moniptv;

import android.app.Application;
import android.os.Handler;
import android.os.Looper;
import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintWriter;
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
            try (PrintWriter w = new PrintWriter(new FileOutputStream(crashFile()))) {
                w.println("Mon IPTV " + Updater.installed(this).versionName + ", Android " + android.os.Build.VERSION.RELEASE + " (API " + android.os.Build.VERSION.SDK_INT + "), "
                        + android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL);
                e.printStackTrace(w);
            } catch (Exception ignored) { }
            if (before != null) before.uncaughtException(t, e);
        });
        library = new Library(this);
        com.google.android.exoplayer2.ext.ffmpeg.FfmpegLibrary.setLibraries("ffmpeg");
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_RUNNING_LOW) Images.release();
    }

    public File crashFile() { return new File(getFilesDir(), "crash.txt"); }
}
