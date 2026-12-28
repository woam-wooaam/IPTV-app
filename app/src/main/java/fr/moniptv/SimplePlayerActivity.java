package fr.moniptv;

import android.app.Activity;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.MediaController;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.VideoView;
import fr.moniptv.core.Channel;
import fr.moniptv.core.History;
import fr.moniptv.core.Http;
import fr.moniptv.core.Text;
import java.net.MalformedURLException;
import java.net.URL;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Plays with the player built into Android. Fewer functions, but it shares no code with the main one. */
public final class SimplePlayerActivity extends Activity {
    private List<Channel> queue;
    private int index, tries;
    private Channel channel;
    private VideoView video;
    private MediaController controls;
    private ProgressBar spinner;
    private TextView title, problem;
    private boolean ready;
    private final Runnable hideTitle = () -> title.setVisibility(View.GONE), again = this::open;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            savePlace(false);
            App.UI.postDelayed(this, 10_000);
        }
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        queue = PlayerActivity.queue;
        if (queue == null || queue.isEmpty()) { finish(); return; }
        index = Math.max(0, Math.min(b != null ? b.getInt("index") : getIntent().getIntExtra("index", 0), queue.size() - 1));
        channel = queue.get(index);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        video = new VideoView(this);
        root.addView(video, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        spinner = new ProgressBar(this);
        root.addView(spinner, new FrameLayout.LayoutParams(Ui.dp(this, 56), Ui.dp(this, 56), Gravity.CENTER));
        title = Ui.line(this, "", 21, Color.WHITE, true);
        int p = Ui.dp(this, 28);
        title.setPadding(p, p, p, p);
        title.setBackgroundColor(0x99000000);
        root.addView(title, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        problem = Ui.text(this, "", 17, Color.WHITE, false);
        problem.setGravity(Gravity.CENTER);
        problem.setPadding(p, p, p, p);
        problem.setVisibility(View.GONE);
        root.addView(problem, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
        setContentView(root);
        controls = new MediaController(this) {
            /** Android's controls keep the Back key for themselves: one press must leave. */
            @Override public boolean dispatchKeyEvent(KeyEvent e) {
                if (e.getKeyCode() == KeyEvent.KEYCODE_BACK && e.getAction() == KeyEvent.ACTION_UP) { hide(); return true; }
                return super.dispatchKeyEvent(e);
            }
        };
        if (queue.size() > 1) controls.setPrevNextListeners(v -> zap(1), v -> zap(-1));
        video.setMediaController(controls);
        video.setOnPreparedListener(m -> {
            App.step("lecteur Android prêt");
            ready = true;
            tries = 0;
            spinner.setVisibility(View.GONE);
            problem.setVisibility(View.GONE);
            History.Entry e = resumable() && !getIntent().getBooleanExtra("restart", false) ? App.me.library.history.get(channel.url) : null;
            getIntent().removeExtra("restart");
            if (e != null && e.position > 0 && video.getDuration() > 0) video.seekTo((int) e.position);
            video.start();
        });
        video.setOnInfoListener((m, what, extra) -> {
            if (what == 701) spinner.setVisibility(View.VISIBLE); else if (what == 702 || what == 3) spinner.setVisibility(View.GONE); // buffering starts, ends, first picture
            return false;
        });
        video.setOnErrorListener((m, what, extra) -> {
            App.step("erreur " + what + "/" + extra);
            ready = false;
            if (tries++ < 2) { App.UI.postDelayed(again, 2000); return true; }
            spinner.setVisibility(View.GONE);
            problem.setText("Lecture impossible avec le lecteur Android (" + what + "/" + extra + ").\nDans le menu des listes, « Lecteur vidéo » permet d'en choisir un autre.");
            problem.setVisibility(View.VISIBLE);
            return true;
        });
        video.setOnCompletionListener(m -> {
            savePlace(true);
            if (!resumable()) open(); else finish();
        });
    }

    @Override protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b);
        b.putInt("index", index);
    }

    @Override protected void onStart() {
        super.onStart();
        if (channel == null) return;
        Images.release();
        open();
        App.UI.postDelayed(tick, 10_000);
    }

    @Override protected void onStop() {
        super.onStop();
        for (Runnable r : new Runnable[] {tick, hideTitle, again}) App.UI.removeCallbacks(r);
        if (channel == null) return;
        savePlace(true);
        controls.hide();
        video.stopPlayback();
        PlayerActivity.playing = null;
    }

    @SuppressWarnings("deprecation")
    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus) getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    private boolean resumable() { return channel.type != Channel.LIVE || channel.url.startsWith("file:"); }

    private void open() {
        ready = false;
        spinner.setVisibility(View.VISIBLE);
        problem.setVisibility(View.GONE);
        title.setText(channel.name);
        title.setVisibility(View.VISIBLE);
        App.UI.removeCallbacks(hideTitle);
        App.UI.postDelayed(hideTitle, 5000);
        Map<String, String> h = new HashMap<>();
        h.put("User-Agent", channel.userAgent != null ? channel.userAgent : Http.USER_AGENT);
        if (channel.referrer != null) h.put("Referer", channel.referrer);
        try {
            String secret = channel.auth == null ? null : channel.auth.headerFor(new URL(channel.url));
            if (secret != null) h.put("Authorization", secret);
        } catch (MalformedURLException e) { /* a local file */ }
        PlayerActivity.playing = channel.url;
        App.step("ouverture avec le lecteur Android");
        Uri u = Uri.parse(channel.url);
        if (channel.url.startsWith("file:")) {
            java.io.File f = new java.io.File(String.valueOf(u.getPath()));
            Recording r = fr.moniptv.core.Pieces.of(f).size() > 1 ? Recording.read(f.getParentFile()) : null;
            if (r != null) u = ShareProvider.uri(r, f); // puts the pieces together
        }
        video.setVideoURI(u, h);
        video.requestFocus();
    }

    private void savePlace(boolean leaving) {
        if (!ready || !resumable() || video.getDuration() <= 0) return;
        Channel next = channel.show != null && index + 1 < queue.size() && channel.show.equals(queue.get(index + 1).show) ? queue.get(index + 1) : null;
        App.me.library.history.update(channel, video.getCurrentPosition(), video.getDuration(), next);
        if (leaving) App.IO.execute(App.me.library.history::save);
    }

    private void zap(int step) {
        if (queue.size() < 2) return;
        savePlace(true);
        App.UI.removeCallbacks(again);
        index = (index + step + queue.size()) % queue.size();
        channel = queue.get(index);
        tries = 0;
        video.stopPlayback();
        open();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        boolean next = k == KeyEvent.KEYCODE_CHANNEL_UP || k == KeyEvent.KEYCODE_MEDIA_NEXT, previous = k == KeyEvent.KEYCODE_CHANNEL_DOWN || k == KeyEvent.KEYCODE_MEDIA_PREVIOUS;
        if (!controls.isShowing() && !resumable()) { next |= k == KeyEvent.KEYCODE_DPAD_UP; previous |= k == KeyEvent.KEYCODE_DPAD_DOWN; }
        if (next || previous) {
            if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) zap(next ? 1 : -1);
            return true;
        }
        if ((k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER) && !controls.isShowing()) {
            if (e.getAction() == KeyEvent.ACTION_UP && ready) controls.show();
            return true;
        }
        return super.dispatchKeyEvent(e);
    }
}
