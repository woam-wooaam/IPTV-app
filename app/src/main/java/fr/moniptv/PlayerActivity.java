package fr.moniptv;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.PixelCopy;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import com.google.android.exoplayer2.C;
import com.google.android.exoplayer2.DefaultLoadControl;
import com.google.android.exoplayer2.ExoPlaybackException;
import com.google.android.exoplayer2.Format;
import com.google.android.exoplayer2.ParserException;
import com.google.android.exoplayer2.Player;
import com.google.android.exoplayer2.RendererCapabilities;
import com.google.android.exoplayer2.SimpleExoPlayer;
import com.google.android.exoplayer2.analytics.AnalyticsListener;
import com.google.android.exoplayer2.audio.AudioAttributes;
import com.google.android.exoplayer2.extractor.DefaultExtractorsFactory;
import com.google.android.exoplayer2.extractor.ts.DefaultTsPayloadReaderFactory;
import com.google.android.exoplayer2.source.BehindLiveWindowException;
import com.google.android.exoplayer2.source.MediaSource;
import com.google.android.exoplayer2.source.ProgressiveMediaSource;
import com.google.android.exoplayer2.source.TrackGroupArray;
import com.google.android.exoplayer2.source.UnrecognizedInputFormatException;
import com.google.android.exoplayer2.source.dash.DashMediaSource;
import com.google.android.exoplayer2.source.hls.HlsMediaSource;
import com.google.android.exoplayer2.text.Cue;
import com.google.android.exoplayer2.text.TextOutput;
import com.google.android.exoplayer2.trackselection.DefaultTrackSelector;
import com.google.android.exoplayer2.trackselection.MappingTrackSelector;
import com.google.android.exoplayer2.trackselection.TrackSelectionArray;
import com.google.android.exoplayer2.upstream.AuthHttpDataSource;
import com.google.android.exoplayer2.upstream.DataSource;
import com.google.android.exoplayer2.upstream.DefaultDataSourceFactory;
import com.google.android.exoplayer2.upstream.DefaultLoadErrorHandlingPolicy;
import com.google.android.exoplayer2.upstream.HttpDataSource;
import com.google.android.exoplayer2.util.MimeTypes;
import com.google.android.exoplayer2.video.VideoListener;
import fr.moniptv.core.Channel;
import fr.moniptv.core.Countries;
import fr.moniptv.core.History;
import fr.moniptv.core.Http;
import fr.moniptv.core.Text;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class PlayerActivity extends Activity implements Player.EventListener, VideoListener, TextOutput {
    /** What the previous / next buttons walk through. Set by the caller just before starting. */
    static List<Channel> queue;
    /** Address being played, or null. */
    static volatile String playing;

    private static final int AUTO = 0, HLS = 1, DASH = 2, FILE = 3;
    private static final String[] FITS = {"Image entière", "Plein écran (rogné)", "Étiré"};

    private int index;
    private Channel channel;
    private SimpleExoPlayer player;
    private DefaultTrackSelector selector;
    private int kind;
    private boolean triedOther;
    private int retries;
    private long resumeAt;
    /** Ignore the saved place, once. */
    private boolean restart;
    private long savedAt;
    private int fit;
    private float ratio;
    private boolean dragging;
    /** Second try with Android's software video decoders, when the hardware one shows nothing. */
    private boolean software;
    private boolean pictureShown, infoShown;
    private String videoDecoder = "", audioDecoder = "", lastError = "";
    private int dropped;

    private FrameLayout root;
    /** A SurfaceView, or a TextureView after a crash in Android's own display code. */
    private View surface;
    private View overlay;
    private LinearLayout seekRow;
    private TextView title, subtitle, cuesView, problem, position, total, live, recordLabel;
    private ImageView playButton, favoriteButton, recordButton, previousButton, nextButton, restartButton;
    private ProgressBar spinner;
    private SeekBar seek;

    private final Runnable hide = () -> showControls(false);
    private final Runnable retry = this::open;
    private final Runnable steady = () -> retries = 0;
    private final Runnable jobs = this::updateRecord;
    private final Runnable picture = this::takePicture;
    private int pictures;
    private final Runnable check = this::checkStart;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (overlay.getVisibility() == View.VISIBLE) {
                updateProgress();
                updateRecord();
            }
            if (++seconds % 10 == 0 && player != null && player.isPlaying()) savePlace(false);
            App.UI.postDelayed(this, 1000);
        }
    };
    private int seconds;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (queue == null || queue.isEmpty()) { finish(); return; }
        index = b != null ? b.getInt("index") : getIntent().getIntExtra("index", 0);
        index = Math.max(0, Math.min(index, queue.size() - 1));
        restart = b == null && getIntent().getBooleanExtra("restart", false);
        fit = App.me.library.prefs().getInt("fit", 0);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        build();
        channel = queue.get(index);
        showChannel();
        findPlace();
    }

    /** Contents with a beginning and an end: everything but live channels. */
    private boolean resumable() { return channel.type != Channel.LIVE || isLocal(); }

    private void findPlace() {
        History.Entry e = resumable() && !restart ? App.me.library.history.get(channel.url) : null;
        restart = false;
        resumeAt = e == null ? 0 : e.position;
        if (resumeAt > 0) Toast.makeText(this, "Reprise à " + Text.clock(resumeAt), Toast.LENGTH_SHORT).show();
        savedAt = System.currentTimeMillis();
    }

    /** Remembers where the content is. The disk is written when leaving it, and once a minute. */
    private void savePlace(boolean leaving) {
        if (player == null || !resumable() || isLive() || player.getPlaybackState() == Player.STATE_IDLE) return;
        History h = App.me.library.history;
        boolean chained = channel.show != null && index + 1 < queue.size() && channel.show.equals(queue.get(index + 1).show);
        h.update(channel, player.getPlaybackState() == Player.STATE_ENDED ? player.getDuration() : player.getCurrentPosition(), player.getDuration(), chained ? queue.get(index + 1) : null);
        if (leaving || System.currentTimeMillis() - savedAt > 60_000) {
            savedAt = System.currentTimeMillis();
            App.IO.execute(h::save);
        }
    }

    @Override protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b);
        b.putInt("index", index);
    }

    @Override protected void onStart() {
        super.onStart();
        if (channel == null) return;
        RecordService.LISTENERS.add(jobs);
        Images.release(); // leaves the memory to the video
        create();
        open();
        App.UI.post(tick);
        showControls(true);
    }

    @Override protected void onStop() {
        super.onStop();
        if (player != null) {
            savePlace(true);
            resumeAt = isLive() ? 0 : Math.max(0, player.getCurrentPosition());
            player.release();
            player = null;
            playing = null;
        }
        RecordService.LISTENERS.remove(jobs);
        for (Runnable r : new Runnable[] {hide, retry, steady, tick, picture, check}) App.UI.removeCallbacks(r);
    }

    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus) immersive();
    }

    @SuppressWarnings("deprecation")
    private void immersive() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    // ---- Playback ----

    private void create() {
        // On a TV these two only do harm: the HDMI link drops for a moment when the picture mode changes, which Android
        // reports like unplugged headphones, and the video would stay paused at the start.
        boolean tv = Ui.isTv(this);
        selector = new DefaultTrackSelector(this);
        selector.setParameters(Quality.apply(selector.buildUponParameters()).setPreferredAudioLanguage(Locale.getDefault().getLanguage()));
        DefaultLoadControl buffer = new DefaultLoadControl.Builder().setBufferDurationsMs(15000, 50000, 1500, 3000).createDefaultLoadControl();
        player = new SimpleExoPlayer.Builder(this, new Decoders(this, software))
                .setTrackSelector(selector).setLoadControl(buffer).build();
        player.setAudioAttributes(new AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.CONTENT_TYPE_MOVIE).build(), !tv);
        player.setHandleAudioBecomingNoisy(!tv);
        player.addAnalyticsListener(new AnalyticsListener() {
            @Override public void onDecoderInitialized(EventTime t, int type, String name, long ms) {
                if (type == C.TRACK_TYPE_VIDEO) videoDecoder = name; else audioDecoder = name;
                App.step(name);
            }
            @Override public void onDroppedVideoFrames(EventTime t, int n, long ms) { dropped += n; }
        });
        if (surface instanceof TextureView) player.setVideoTextureView((TextureView) surface); else player.setVideoSurfaceView((SurfaceView) surface);
        player.addListener(this);
        player.addVideoListener(this);
        player.addTextOutput(this);
        player.setPlayWhenReady(true);
        kind = AUTO;
        triedOther = false;
    }

    private static int guess(String url) {
        String u = url.toLowerCase(Locale.ROOT);
        if (u.contains(".m3u8") || u.contains("format=m3u8") || u.contains("output=m3u8") || u.contains("type=m3u8")) return HLS;
        return u.contains(".mpd") ? DASH : FILE;
    }

    private void open() {
        if (player == null) return;
        if (kind == AUTO) kind = guess(channel.url);
        playing = channel.url;
        App.step("ouverture " + (kind == HLS ? "HLS" : kind == DASH ? "DASH" : "fichier") + (surface instanceof TextureView ? ", affichage de secours" : ""));
        AuthHttpDataSource.Factory http = new AuthHttpDataSource.Factory(channel.userAgent != null ? channel.userAgent : Http.USER_AGENT, channel.auth);
        if (channel.referrer != null) http.getDefaultRequestProperties().set("Referer", channel.referrer);
        DataSource.Factory plain = new DefaultDataSourceFactory(this, null, http), data = () -> new PiecesDataSource(plain.createDataSource());
        Uri uri = Uri.parse(channel.url);
        MediaSource source;
        // Fail fast: the retries of this class explain themselves on screen.
        DefaultLoadErrorHandlingPolicy policy = new DefaultLoadErrorHandlingPolicy(2);
        if (kind == HLS) source = new HlsMediaSource.Factory(data).setLoadErrorHandlingPolicy(policy).createMediaSource(uri);
        else if (kind == DASH) source = new DashMediaSource.Factory(data).setLoadErrorHandlingPolicy(policy).createMediaSource(uri);
        else source = new ProgressiveMediaSource.Factory(data, new DefaultExtractorsFactory()
                    .setTsExtractorFlags(DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES)).setLoadErrorHandlingPolicy(policy).createMediaSource(uri);
        problem.setVisibility(View.GONE);
        spinner.setVisibility(View.VISIBLE);
        boolean seekTo = resumeAt > 0;
        if (seekTo) player.seekTo(resumeAt);
        player.prepare(source, !seekTo, false);
        resumeAt = 0;
        pictureShown = false;
        App.UI.removeCallbacks(check);
        App.UI.postDelayed(check, 12000);
    }

    /** Twelve seconds after opening: never leave the person in front of a silent black screen. */
    private void checkStart() {
        if (player == null || pictureShown || problem.getVisibility() == View.VISIBLE) return;
        int state = player.getPlaybackState();
        boolean video = player.getVideoFormat() != null || videoTracks();
        if (state == Player.STATE_READY && !video) return; // radio
        if (state == Player.STATE_READY && !player.getPlayWhenReady()) return; // paused by the person
        if (state == Player.STATE_READY && !software && !isLocal()) {
            restartPlayer(true);
            return;
        }
        tell(state == Player.STATE_READY ? "L'appareil n'arrive pas à afficher cette vidéo." : "Le serveur tarde à répondre. L'attente continue…");
        App.UI.postDelayed(check, 12000);
    }

    private boolean videoTracks() {
        MappingTrackSelector.MappedTrackInfo info = selector.getCurrentMappedTrackInfo();
        return info != null && info.getTypeSupport(C.TRACK_TYPE_VIDEO) != MappingTrackSelector.MappedTrackInfo.RENDERER_SUPPORT_NO_TRACKS;
    }

    private void restartPlayer(boolean soft) {
        long at = isLive() ? 0 : player.getCurrentPosition();
        player.release();
        software = soft;
        videoDecoder = audioDecoder = "";
        int k = kind;
        boolean t = triedOther;
        create();
        kind = k;
        triedOther = t;
        resumeAt = at;
        open();
    }

    @Override public void onRenderedFirstFrame() {
        pictureShown = true;
        App.step("première image");
        App.UI.removeCallbacks(check);
        if (!infoShown) problem.setVisibility(View.GONE);
    }

    private void tell(String s) {
        String hint = RecordService.running() && !isLocal() ? "\nUn enregistrement est en cours : ton abonnement n'autorise peut-être qu'une connexion à la fois. Les téléchargements peuvent être mis en pause dans « Enregistrements »." : "";
        problem.setText(s + hint + "\n\n" + info());
        problem.setVisibility(View.VISIBLE);
    }

    /** Technical summary, to photograph and send. Addresses are removed: they contain the login. */
    private String info() {
        StringBuilder b = new StringBuilder("Mon IPTV ").append(Updater.installed(this).versionName).append(" · ").append(android.os.Build.MODEL).append(" · API ").append(android.os.Build.VERSION.SDK_INT);
        b.append("\nType ").append(kind == HLS ? "HLS" : kind == DASH ? "DASH" : "fichier ou TS").append(" · essai ").append(retries + 1).append(software ? " · décodeur logiciel" : "").append(NativeGuard.avoided(NativeGuard.SOUND) ? " · son de secours" : "").append(surface instanceof TextureView ? " · affichage de secours" : "");
        if (player != null) {
            int s = player.getPlaybackState();
            b.append("\nÉtat ").append(s == Player.STATE_IDLE ? "arrêté" : s == Player.STATE_BUFFERING ? "chargement" : s == Player.STATE_READY ? "prêt" : "terminé").append(player.getPlayWhenReady() ? "" : ", en pause")
                    .append(player.getPlaybackSuppressionReason() == 0 ? "" : ", son réservé par une autre appli").append(" · avance ").append(Math.max(0, player.getBufferedPosition() - player.getCurrentPosition()) / 1000).append(" s");
            Format v = player.getVideoFormat(), a = player.getAudioFormat();
            b.append("\nImage ").append(v == null ? "aucune" : v.sampleMimeType + " " + v.width + "x" + v.height).append(" ").append(videoDecoder).append(dropped > 0 ? " · images perdues " + dropped : "");
            b.append("\nSon ").append(a == null ? "aucun" : codec(a) + " " + a.channelCount + " canaux").append(" ").append(audioDecoder);
        }
        if (!lastError.isEmpty()) b.append("\nErreur ").append(lastError);
        return b.toString();
    }

    private void toggleInfo() {
        infoShown = !infoShown;
        if (infoShown) { problem.setText(info()); problem.setVisibility(View.VISIBLE); } else problem.setVisibility(View.GONE);
        later();
    }

    private void zap(int step) {
        if (queue.size() < 2 || player == null) return;
        savePlace(true);
        index = (index + step + queue.size()) % queue.size();
        channel = queue.get(index);
        App.UI.removeCallbacks(retry);
        App.UI.removeCallbacks(steady);
        App.UI.removeCallbacks(picture);
        App.UI.removeCallbacks(check);
        pictures = 0;
        lastError = videoDecoder = audioDecoder = "";
        dropped = 0;
        infoShown = false;
        if (software) { player.release(); software = false; create(); }
        kind = AUTO;
        triedOther = false;
        retries = 0;
        findPlace();
        ratio = 0;
        cuesView.setVisibility(View.GONE);
        player.stop(true);
        player.setPlayWhenReady(true);
        selector.setParameters(selector.buildUponParameters().clearSelectionOverrides());
        showChannel();
        open();
        showControls(true);
    }

    private boolean isLocal() { return channel.url.startsWith("file:"); }

    private boolean isLive() {
        return player == null || player.getDuration() == C.TIME_UNSET || player.isCurrentWindowDynamic();
    }

    @Override public void onTracksChanged(TrackGroupArray groups, TrackSelectionArray selections) {
        List<String> spoken = new ArrayList<>();
        for (int g = 0; g < groups.length; g++) for (int t = 0; t < groups.get(g).length; t++) {
            Format f = groups.get(g).getFormat(t);
            if (MimeTypes.isAudio(f.sampleMimeType)) spoken.add(f.language);
        }
        if (!isLocal()) Sorter.heard(channel, spoken);
        MappingTrackSelector.MappedTrackInfo info = selector.getCurrentMappedTrackInfo();
        if (info == null || info.getTypeSupport(C.TRACK_TYPE_AUDIO) != MappingTrackSelector.MappedTrackInfo.RENDERER_SUPPORT_UNSUPPORTED_TRACKS) return;
        for (int r = 0; r < info.getRendererCount(); r++) if (info.getRendererType(r) == C.TRACK_TYPE_AUDIO && info.getTrackGroups(r).length > 0) {
            Toast.makeText(this, "Son non pris en charge : " + codec(info.getTrackGroups(r).get(0).getFormat(0)), Toast.LENGTH_LONG).show();
            return;
        }
    }

    private static String codec(Format f) {
        String m = f.sampleMimeType == null ? "inconnu" : f.sampleMimeType;
        switch (m) {
            case MimeTypes.AUDIO_AAC: return "AAC";
            case MimeTypes.AUDIO_AC3: return "Dolby AC3";
            case MimeTypes.AUDIO_E_AC3: case MimeTypes.AUDIO_E_AC3_JOC: return "Dolby E-AC3";
            case MimeTypes.AUDIO_TRUEHD: return "Dolby TrueHD";
            case MimeTypes.AUDIO_DTS: case MimeTypes.AUDIO_DTS_HD: return "DTS";
            case MimeTypes.AUDIO_MPEG: case MimeTypes.AUDIO_MPEG_L1: case MimeTypes.AUDIO_MPEG_L2: return "MPEG";
            default: return m.substring(m.indexOf('/') + 1);
        }
    }

    @Override public void onPlayerStateChanged(boolean play, int state) {
        spinner.setVisibility(state == Player.STATE_BUFFERING ? View.VISIBLE : View.GONE);
        playButton.setImageDrawable(getDrawable(play && state != Player.STATE_ENDED ? R.drawable.ic_pause : R.drawable.ic_play));
        if (state == Player.STATE_READY) {
            if (!infoShown) problem.setVisibility(View.GONE);
            App.UI.removeCallbacks(steady);
            App.UI.postDelayed(steady, 15000);
            App.UI.removeCallbacks(picture);
            App.UI.postDelayed(picture, 6000);
        } else if (state == Player.STATE_ENDED) {
            savePlace(true);
            if (channel.type == Channel.LIVE && !isLocal() && player.getDuration() == C.TIME_UNSET) again(null);
            else showControls(true);
        }
        updateProgress();
    }

    @Override public void onPlayerError(ExoPlaybackException e) {
        App.UI.removeCallbacks(steady);
        App.UI.removeCallbacks(check);
        Throwable cause = e.getCause();
        StringBuilder chain = new StringBuilder();
        for (Throwable t = cause; t != null && chain.length() < 260; t = t.getCause())
            chain.append(chain.length() > 0 ? " < " : "").append(t.getClass().getSimpleName()).append(t.getMessage() == null ? "" : ": " + t.getMessage().replaceAll("\\w+://\\S+", "…"));
        lastError = chain.length() > 320 ? chain.substring(0, 320) : chain.toString();
        for (Throwable t = cause; t != null; t = t.getCause()) if (t instanceof BehindLiveWindowException) { open(); return; }
        boolean wrongKind = e.type == ExoPlaybackException.TYPE_SOURCE
                && (kind == FILE ? cause instanceof UnrecognizedInputFormatException : cause instanceof ParserException);
        if (wrongKind && !triedOther && !isLocal()) {
            triedOther = true;
            kind = kind == FILE ? HLS : FILE;
            open();
            return;
        }
        if (!isLive() || player.getCurrentPosition() > 0 && channel.type != Channel.LIVE) resumeAt = player.getCurrentPosition();
        if (e.type == ExoPlaybackException.TYPE_RENDERER && !software) {
            restartPlayer(true);
            return;
        }
        if (e.type == ExoPlaybackException.TYPE_RENDERER || refused(e)) retries = 3; // trying again would not help
        again(explain(e));
    }

    private static boolean refused(ExoPlaybackException e) {
        for (Throwable t = e.getCause(); t != null; t = t.getCause()) if (t instanceof HttpDataSource.InvalidResponseCodeException) {
            int c = ((HttpDataSource.InvalidResponseCodeException) t).responseCode;
            return c == 401 || c == 404 || c == 410; // other refusals may come from the previous connection, still closing
        }
        return false;
    }

    private static String explain(ExoPlaybackException e) {
        if (e.type == ExoPlaybackException.TYPE_RENDERER) return "Cet appareil ne sait pas décoder ce format vidéo.";
        for (Throwable t = e.getCause(); t != null; t = t.getCause()) {
            if (t instanceof HttpDataSource.InvalidResponseCodeException) {
                int c = ((HttpDataSource.InvalidResponseCodeException) t).responseCode;
                if (c == 401 || c == 403) return "Accès refusé par le serveur (" + c + "). Identifiant refusé, abonnement expiré ou chaîne réservée à un pays.";
                return c == 404 ? "Cette chaîne n'existe plus (404)." : "Le serveur a répondu " + c + ".";
            }
            if (t instanceof HttpDataSource.HttpDataSourceException) return "Flux injoignable. Vérifie la connexion, ou la chaîne est hors ligne.";
            if (t instanceof UnrecognizedInputFormatException || t instanceof ParserException) return "Ce lien n'est pas une vidéo lisible.";
        }
        return "Lecture impossible.";
    }

    private void again(String why) {
        spinner.setVisibility(View.GONE);
        if (retries < 3) {
            retries++;
            spinner.setVisibility(View.VISIBLE);
            App.UI.removeCallbacks(retry);
            App.UI.postDelayed(retry, 1500L * retries);
            return;
        }
        tell(why == null ? "Le flux s'est arrêté." : why);
        showControls(true);
    }

    private void playPause() {
        if (player == null) return;
        if (player.getPlaybackState() == Player.STATE_IDLE) { retries = 0; open(); return; }
        if (player.getPlaybackState() == Player.STATE_ENDED) { player.seekTo(0); player.setPlayWhenReady(true); return; }
        player.setPlayWhenReady(!player.getPlayWhenReady());
        showControls(true);
    }

    private void jump(long ms) {
        if (player == null || isLive()) return;
        player.seekTo(Math.max(0, Math.min(player.getDuration(), player.getCurrentPosition() + ms)));
        showControls(true);
        updateProgress();
    }

    // ---- Picture and subtitles ----

    @Override public void onVideoSizeChanged(int w, int h, int rotation, float pixel) {
        ratio = h == 0 ? 0 : w * pixel / h;
        App.step(w + "x" + h);
        applyFit();
    }

    private void applyFit() {
        int w = root.getWidth(), h = root.getHeight();
        if (w == 0 || h == 0) return;
        int sw = w, sh = h;
        if (ratio > 0 && fit != 2) {
            boolean wider = (float) w / h > ratio;
            if (wider == (fit == 0)) sw = Math.round(h * ratio); else sh = Math.round(w / ratio);
        }
        FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) surface.getLayoutParams();
        if (p.width == sw && p.height == sh) return;
        p.width = sw;
        p.height = sh;
        surface.setLayoutParams(p);
    }

    /** Keeps a picture of the video as thumbnail when the content has none. */
    private void takePicture() {
        File f = Images.wanted(channel);
        if (f == null || NativeGuard.avoided(NativeGuard.PICTURE) || player == null || ratio <= 0 || pictures >= 10 || !(surface instanceof SurfaceView) || !((SurfaceView) surface).getHolder().getSurface().isValid()) return;
        if (!player.isPlaying()) { App.UI.postDelayed(picture, 6000); return; }
        pictures++;
        Channel shown = channel;
        Bitmap b = Bitmap.createBitmap(480, Math.max(1, Math.min(960, Math.round(480 / ratio))), Bitmap.Config.ARGB_8888);
        try {
            App.step("capture d'image");
            PixelCopy.request((SurfaceView) surface, b, result -> {
                if (result != PixelCopy.SUCCESS || shown != channel) return;
                App.IO.execute(() -> {
                    if (!Images.save(b, f)) App.UI.post(() -> { if (player != null && shown == channel) App.UI.postDelayed(picture, 20000); });
                });
            }, App.UI);
        } catch (IllegalArgumentException e) {
            // The surface has just gone away.
        }
    }

    @Override public void onCues(List<Cue> cues) {
        StringBuilder b = new StringBuilder();
        for (Cue c : cues) if (c.text != null) b.append(b.length() > 0 ? "\n" : "").append(c.text);
        cuesView.setText(b);
        cuesView.setVisibility(b.length() == 0 ? View.GONE : View.VISIBLE);
    }

    private void tracks() {
        MappingTrackSelector.MappedTrackInfo info = player == null ? null : selector.getCurrentMappedTrackInfo();
        Ui.Menu m = new Ui.Menu(this, "Son, sous-titres, qualité, lecteur externe");
        int n = 0;
        if (info != null) for (int r = 0; r < info.getRendererCount(); r++) {
            int type = info.getRendererType(r);
            if (type == C.TRACK_TYPE_VIDEO) {
                TrackGroupArray pictures = info.getTrackGroups(r);
                int video = r, several = 0;
                for (int g = 0; g < pictures.length; g++) several += pictures.get(g).length;
                if (several < 2) continue; // most channels come in one quality only
                n++;
                m.add("Qualité : automatique", () -> selector.setParameters(Quality.apply(selector.buildUponParameters().clearSelectionOverrides(video))));
                for (int g = 0; g < pictures.length; g++) for (int t = 0; t < pictures.get(g).length; t++) {
                    if (info.getTrackSupport(r, g, t) != RendererCapabilities.FORMAT_HANDLED) continue;
                    int group = g, track = t;
                    Format f = pictures.get(g).getFormat(t);
                    m.add("Qualité : " + (f.height > 0 ? f.height + "p" : "") + (f.bitrate > 0 ? (f.height > 0 ? ", " : "") + String.format(Locale.FRENCH, "%.1f Mbit/s", f.bitrate / 1e6) : ""),
                            () -> selector.setParameters(selector.buildUponParameters().setSelectionOverride(video, pictures, new DefaultTrackSelector.SelectionOverride(group, track))));
                }
                continue;
            }
            if (type != C.TRACK_TYPE_AUDIO && type != C.TRACK_TYPE_TEXT) continue;
            TrackGroupArray groups = info.getTrackGroups(r);
            int renderer = r;
            boolean text = type == C.TRACK_TYPE_TEXT;
            if (groups.length == 0) continue;
            if (text) m.add("Sous-titres : désactivés", () -> selector.setParameters(selector.buildUponParameters().setRendererDisabled(renderer, true)));
            for (int g = 0; g < groups.length; g++) for (int t = 0; t < groups.get(g).length; t++) {
                if (info.getTrackSupport(r, g, t) != RendererCapabilities.FORMAT_HANDLED) continue;
                int group = g, track = t;
                n++;
                m.add((text ? "Sous-titres : " : "Son : ") + describe(groups.get(g).getFormat(t), n), () -> selector.setParameters(selector.buildUponParameters()
                        .setRendererDisabled(renderer, false).setSelectionOverride(renderer, groups, new DefaultTrackSelector.SelectionOverride(group, track))));
            }
        }
        m.add("Lire avec un lecteur externe", () -> {
            savePlace(true);
            Players.elsewhere(this, channel, null, false, this::finish);
        });
        m.show();
    }

    private static String describe(Format f, int n) {
        String s = f.language == null || f.language.equals("und") ? "" : new Locale(f.language).getDisplayLanguage(Locale.FRENCH);
        if (f.label != null && !f.label.equalsIgnoreCase(s)) s = s.isEmpty() ? f.label : s + " (" + f.label + ")";
        if (s.isEmpty()) s = "piste " + n;
        if (f.channelCount > 2) s += ", " + (f.channelCount - 1) + ".1";
        return MimeTypes.isAudio(f.sampleMimeType) ? s + " · " + codec(f) : s;
    }

    // ---- Remote control ----

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN, first = down && e.getRepeatCount() == 0;
        boolean open = overlay != null && overlay.getVisibility() == View.VISIBLE;
        switch (k) {
            case KeyEvent.KEYCODE_CHANNEL_UP: case KeyEvent.KEYCODE_PAGE_UP: case KeyEvent.KEYCODE_MEDIA_NEXT:
                if (first) zap(1);
                return true;
            case KeyEvent.KEYCODE_CHANNEL_DOWN: case KeyEvent.KEYCODE_PAGE_DOWN: case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
                if (first) zap(-1);
                return true;
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE: case KeyEvent.KEYCODE_HEADSETHOOK: case KeyEvent.KEYCODE_SPACE:
                if (first) playPause();
                return true;
            case KeyEvent.KEYCODE_MEDIA_PLAY: case KeyEvent.KEYCODE_MEDIA_PAUSE:
                if (first && player != null) player.setPlayWhenReady(k == KeyEvent.KEYCODE_MEDIA_PLAY);
                return true;
            case KeyEvent.KEYCODE_MEDIA_STOP:
                if (first) finish();
                return true;
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
                if (down) jump(30000);
                return true;
            case KeyEvent.KEYCODE_MEDIA_REWIND:
                if (down) jump(-30000);
                return true;
            case KeyEvent.KEYCODE_MEDIA_RECORD:
                if (first) record();
                return true;
            case KeyEvent.KEYCODE_MENU: case KeyEvent.KEYCODE_INFO:
                if (first) showControls(!open);
                return true;
            case KeyEvent.KEYCODE_BACK:
                if (!open || Ui.isTv(this) == false) break;
                if (e.getAction() == KeyEvent.ACTION_UP) showControls(false);
                return true;
            case KeyEvent.KEYCODE_DPAD_UP: case KeyEvent.KEYCODE_DPAD_DOWN:
                if (open) break;
                if (first) { if (queue.size() > 1 && isLive()) zap(k == KeyEvent.KEYCODE_DPAD_UP ? 1 : -1); else showControls(true); }
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT: case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (open) break;
                if (down) { if (isLive()) showControls(true); else jump(k == KeyEvent.KEYCODE_DPAD_LEFT ? -10000 : 10000); }
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_ENTER: case KeyEvent.KEYCODE_NUMPAD_ENTER:
                if (open) break;
                if (first) opening = true;
                if (e.getAction() == KeyEvent.ACTION_UP && opening) { opening = false; showControls(true); }
                return true;
            default:
        }
        if (open && down) later();
        return super.dispatchKeyEvent(e);
    }

    /** OK opens the controls on release, so that the same press does not also click a button. */
    private boolean opening;

    private void later() {
        App.UI.removeCallbacks(hide);
        App.UI.postDelayed(hide, 5000);
    }

    private void showControls(boolean on) {
        App.UI.removeCallbacks(hide);
        boolean was = overlay.getVisibility() == View.VISIBLE;
        overlay.setVisibility(on ? View.VISIBLE : View.GONE);
        if (on) {
            updateProgress();
            updateRecord();
            if (!was) playButton.requestFocus();
            if (player == null || player.getPlayWhenReady() || isLive()) later();
        } else immersive();
    }

    // ---- Buttons ----

    private void showChannel() {
        title.setText(channel.name);
        StringBuilder b = new StringBuilder();
        for (String k : channel.countries) b.append(b.length() > 0 ? "  " : "").append(Countries.flag(k)).append(' ').append(Countries.label(k));
        for (String k : channel.groups) b.append(b.length() > 0 ? " · " : "").append(k);
        subtitle.setText(b);
        subtitle.setVisibility(b.length() == 0 ? View.GONE : View.VISIBLE);
        int many = queue.size() > 1 ? View.VISIBLE : View.GONE, online = isLocal() ? View.GONE : View.VISIBLE;
        previousButton.setVisibility(many);
        nextButton.setVisibility(many);
        favoriteButton.setVisibility(online);
        recordButton.setVisibility(online);
        restartButton.setVisibility(resumable() ? View.VISIBLE : View.GONE);
        problem.setVisibility(View.GONE);
        updateFavorite();
        updateRecord();
        updateProgress();
    }

    private void updateFavorite() {
        boolean on = App.me.library.isFavorite(channel);
        favoriteButton.setImageDrawable(Ui.icon(this, on ? R.drawable.ic_star : R.drawable.ic_star_border, Color.WHITE, 24));
        favoriteButton.setImageTintList(android.content.res.ColorStateList.valueOf(on ? Ui.ACCENT : Ui.TEXT));
    }

    private void updateRecord() {
        RecordService.Job j = RecordService.byUrl(channel.url);
        if (j == null && recordLabel.getVisibility() == View.GONE && recordButton.getDrawable() != null) return;
        recordButton.setImageDrawable(getDrawable(j != null ? R.drawable.ic_stop : R.drawable.ic_record));
        recordButton.setContentDescription(j != null ? "Arrêter l'enregistrement" : "Enregistrer");
        recordLabel.setVisibility(j != null ? View.VISIBLE : View.GONE);
        if (j != null) recordLabel.setText("REC  " + (j.percent() >= 0 ? j.percent() + " %" : Text.clock(j.elapsedMs())) + "  " + Text.size(j.bytes()));
    }

    private void record() {
        if (isLocal()) return;
        RecordService.Job j = RecordService.byUrl(channel.url);
        if (j != null) MainActivity.stopOrPause(this, j); else MainActivity.record(this, channel);
        showControls(true);
    }

    private void updateProgress() {
        boolean l = isLive();
        seekRow.setVisibility(l ? View.GONE : View.VISIBLE);
        live.setVisibility(l && player != null && player.getPlaybackState() == Player.STATE_READY && !isLocal() ? View.VISIBLE : View.GONE);
        if (l || dragging) return;
        long d = player.getDuration(), p = player.getCurrentPosition();
        seek.setMax((int) (d / 1000));
        seek.setKeyProgressIncrement(10);
        seek.setProgress((int) (p / 1000));
        seek.setSecondaryProgress((int) (player.getBufferedPosition() / 1000));
        position.setText(Text.clock(p));
        total.setText(Text.clock(d));
    }

    private int dp(float v) { return Ui.dp(this, v); }

    private static GradientDrawable shade(GradientDrawable.Orientation o) { return new GradientDrawable(o, new int[] {0xE6000000, 0x00000000}); }

    private TextView badge(int color) {
        TextView t = Ui.text(this, "", 13, Color.WHITE, true);
        t.setPadding(dp(8), dp(3), dp(8), dp(3));
        t.setBackground(Ui.shape(color, dp(6), 0, 0));
        t.setVisibility(View.GONE);
        return t;
    }

    private void build() {
        int side = Ui.isTv(this) ? dp(40) : dp(20);
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        root.setOnClickListener(v -> showControls(overlay.getVisibility() != View.VISIBLE));
        root.addOnLayoutChangeListener((v, a, b, c, d, e, f, g, h) -> { if (c - a != g - e || d - b != h - f) root.post(this::applyFit); });
        // Clicks go through the root view, but the remote control must never stop on it.
        root.setFocusable(false);
        surface = NativeGuard.avoided(NativeGuard.SURFACE) ? new TextureView(this) : new SurfaceView(this);
        root.addView(surface, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));

        cuesView = Ui.text(this, "", Ui.isTv(this) ? 24 : 18, Color.WHITE, true);
        cuesView.setGravity(Gravity.CENTER);
        cuesView.setPadding(dp(10), dp(4), dp(10), dp(4));
        cuesView.setBackground(Ui.shape(0xB0000000, dp(6), 0, 0));
        cuesView.setVisibility(View.GONE);
        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        cp.setMargins(side, 0, side, dp(32));
        root.addView(cuesView, cp);

        spinner = new ProgressBar(this);
        root.addView(spinner, new FrameLayout.LayoutParams(dp(56), dp(56), Gravity.CENTER));
        problem = Ui.text(this, "", 16, Color.WHITE, false);
        problem.setGravity(Gravity.CENTER);
        problem.setPadding(dp(20), dp(14), dp(20), dp(14));
        problem.setBackground(Ui.shape(0xE618202E, dp(14), 0, 0));
        problem.setVisibility(View.GONE);
        FrameLayout.LayoutParams pp = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER);
        pp.setMargins(side, 0, side, 0);
        root.addView(problem, pp);

        FrameLayout o = new FrameLayout(this);
        overlay = o;
        LinearLayout top = Ui.box(this, true);
        top.setPadding(side, dp(20), side, dp(40));
        top.setBackground(shade(GradientDrawable.Orientation.TOP_BOTTOM));
        LinearLayout line = Ui.box(this, false);
        line.setGravity(Gravity.CENTER_VERTICAL);
        title = Ui.line(this, "", 21, Color.WHITE, true);
        live = badge(0xFF2F6FDE);
        live.setText("DIRECT");
        recordLabel = badge(Ui.REC);
        line.addView(title, Ui.lp(0, -2, 1));
        line.addView(live, Ui.margin(Ui.lp(-2, -2, 0), dp(12), 0, 0, 0));
        line.addView(recordLabel, Ui.margin(Ui.lp(-2, -2, 0), dp(8), 0, 0, 0));
        subtitle = Ui.line(this, "", 14, 0xFFC9D2E0, false);
        top.addView(line);
        top.addView(subtitle);
        o.addView(top, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        LinearLayout bottom = Ui.box(this, true);
        bottom.setPadding(side, dp(40), side, dp(18));
        bottom.setBackground(shade(GradientDrawable.Orientation.BOTTOM_TOP));
        seekRow = Ui.box(this, false);
        seekRow.setGravity(Gravity.CENTER_VERTICAL);
        position = Ui.text(this, "00:00", 14, Color.WHITE, false);
        total = Ui.text(this, "00:00", 14, Color.WHITE, false);
        seek = new SeekBar(this);
        seek.setBackground(Ui.states(this, 0, 12));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int v, boolean user) {
                if (!user || player == null) return;
                position.setText(Text.clock(v * 1000L));
                if (!dragging) player.seekTo(v * 1000L); // arrow keys
                later();
            }
            @Override public void onStartTrackingTouch(SeekBar s) { dragging = true; }
            @Override public void onStopTrackingTouch(SeekBar s) {
                dragging = false;
                if (player != null) player.seekTo(s.getProgress() * 1000L);
            }
        });
        seekRow.addView(position);
        seekRow.addView(seek, Ui.margin(Ui.lp(0, dp(36), 1), dp(8), 0, dp(8), 0));
        seekRow.addView(total);
        bottom.addView(seekRow, Ui.lp(-1, -2, 0));

        LinearLayout row = Ui.box(this, false);
        row.setGravity(Gravity.CENTER_VERTICAL);
        previousButton = Ui.iconButton(this, R.drawable.ic_previous, "Chaîne précédente", v -> zap(-1));
        playButton = Ui.iconButton(this, R.drawable.ic_pause, "Lecture ou pause", v -> playPause());
        nextButton = Ui.iconButton(this, R.drawable.ic_next, "Chaîne suivante", v -> zap(1));
        restartButton = Ui.iconButton(this, R.drawable.ic_replay, "Reprendre au début", v -> {
            if (player == null || isLive()) return;
            player.seekTo(0);
            player.setPlayWhenReady(true);
            showControls(true);
        });
        recordButton = Ui.iconButton(this, R.drawable.ic_record, "Enregistrer", v -> record());
        recordButton.setImageTintList(android.content.res.ColorStateList.valueOf(Ui.REC));
        favoriteButton = Ui.iconButton(this, R.drawable.ic_star_border, "Favori", v -> {
            App.me.library.toggleFavorite(channel);
            updateFavorite();
            later();
        });
        ImageView sound = Ui.iconButton(this, R.drawable.ic_subtitles, "Son, sous-titres, qualité, lecteur externe", v -> tracks());
        ImageView size = Ui.iconButton(this, R.drawable.ic_aspect, "Format de l'image", v -> {
            fit = (fit + 1) % FITS.length;
            App.me.library.prefs().edit().putInt("fit", fit).apply();
            applyFit();
            Toast.makeText(this, FITS[fit], Toast.LENGTH_SHORT).show();
            later();
        });
        ImageView about = Ui.iconButton(this, R.drawable.ic_info, "Informations techniques", v -> toggleInfo());
        int s = dp(52);
        for (View v : new View[] {previousButton, playButton, nextButton, restartButton, recordButton}) row.addView(v, Ui.margin(Ui.lp(s, s, 0), 0, 0, dp(8), 0));
        row.addView(new View(this), Ui.lp(0, 1, 1));
        for (View v : new View[] {favoriteButton, sound, size, about}) row.addView(v, Ui.margin(Ui.lp(s, s, 0), dp(8), 0, 0, 0));
        bottom.addView(row, Ui.lp(-1, -2, 0));
        o.addView(bottom, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        root.addView(o, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
    }
}
