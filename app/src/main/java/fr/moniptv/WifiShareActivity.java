package fr.moniptv;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import fr.moniptv.core.Qr;
import fr.moniptv.core.ShareServer;
import fr.moniptv.core.Text;
import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Downloads from a phone or computer on the same network, only while this screen is open. */
public final class WifiShareActivity extends Activity implements ShareServer.Source {
    private ShareServer server;
    private TextView status;
    private volatile boolean open;
    /** Percent of each conversion; problems are kept apart. */
    private final Map<String, Integer> progress = new ConcurrentHashMap<>();
    private final Map<String, String> problems = new ConcurrentHashMap<>();
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (server == null) return;
            int n = server.downloads(), busy = 0;
            for (int p : progress.values()) if (p >= 0 && p < ShareServer.READY) busy++;
            status.setText(n > 0 ? n > 1 ? n + " téléchargements en cours" : "Téléchargement en cours" : busy > 0 ? "Préparation d'un MP4…" : "En attente d'un appareil");
            App.UI.postDelayed(this, 1000);
        }
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    @Override protected void onStart() {
        super.onStart();
        open = true;
        // Android forbids network work on the main thread.
        App.IO.execute(() -> {
            String host = ShareServer.address(), problem = host == null ? "Connecte d'abord cet appareil à ton réseau, en Wi-Fi ou par câble." : null;
            ShareServer s = null;
            if (host != null) try { s = new ShareServer(this); } catch (IOException | RuntimeException e) { problem = "Partage impossible : " + Library.explain(e); }
            ShareServer started = s;
            String why = problem;
            App.UI.post(() -> {
                if (!open || server != null) { stop(started); return; } // left in the meantime
                server = started;
                build(started != null ? started.url(host) : null, why);
                if (started != null) App.UI.post(tick);
            });
        });
    }

    @Override protected void onStop() {
        super.onStop();
        open = false;
        App.UI.removeCallbacks(tick);
        stop(server);
        server = null;
    }

    private static void stop(ShareServer s) { if (s != null) App.IO.execute(s::stop); }

    private void build(String url, String problem) {
        int p = Ui.dp(this, 24);
        boolean wide = getResources().getConfiguration().screenWidthDp >= 700;
        LinearLayout page = Ui.box(this, !wide);
        page.setGravity(Gravity.CENTER);
        page.setPadding(p, p, p, p);
        LinearLayout text = Ui.box(this, true);
        text.addView(Ui.text(this, "Récupérer par Wi-Fi", 24, Ui.TEXT, true));
        status = Ui.text(this, "", 15, Ui.ACCENT, true);
        if (problem != null) {
            text.addView(Ui.text(this, problem, 16, Ui.MUTED, false), Ui.margin(Ui.lp(-1, -2, 0), 0, p / 2, 0, 0));
        } else {
            text.addView(Ui.text(this, "1. Relie ton téléphone ou ton PC au même réseau.\n2. Scanne le code, ou tape cette adresse dans un navigateur :", 16, Ui.TEXT, false), Ui.margin(Ui.lp(-1, -2, 0), 0, p / 2, 0, 0));
            text.addView(Ui.text(this, url, 20, Ui.ACCENT, true), Ui.margin(Ui.lp(-1, -2, 0), 0, p / 3, 0, 0));
            text.addView(Ui.text(this, "3. Télécharge tes enregistrements.\n\nGarde cet écran ouvert : le partage s'arrête quand tu le quittes. Toute personne de ton réseau qui a cette adresse peut télécharger ; elle change à chaque fois.", 16, Ui.TEXT, false),
                    Ui.margin(Ui.lp(-1, -2, 0), 0, p / 3, 0, 0));
            text.addView(status, Ui.margin(Ui.lp(-1, -2, 0), 0, p / 2, 0, 0));
        }
        TextView close = Ui.button(this, "Terminer", 0, v -> finish());
        text.addView(close, Ui.margin(Ui.lp(-2, -2, 0), 0, p / 2, 0, 0));
        if (url != null) {
            ImageView code = new ImageView(this);
            code.setImageBitmap(picture(Qr.encode(url)));
            code.setContentDescription("QR code vers " + url);
            int s = Ui.dp(this, wide ? 260 : 220);
            page.addView(code, Ui.margin(Ui.lp(s, s, 0), 0, 0, wide ? p * 2 : 0, wide ? 0 : p));
        }
        page.addView(text, wide ? Ui.lp(0, -2, 1) : Ui.lp(-1, -2, 0));
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Ui.BG);
        scroll.setFillViewport(true);
        scroll.addView(page, new ViewGroup.LayoutParams(-1, -1));
        setContentView(scroll);
        close.requestFocus();
    }

    /** White border of four squares: without it phones do not see the code. */
    private static Bitmap picture(boolean[][] m) {
        int k = 10, n = (m.length + 8) * k;
        int[] px = new int[n * n];
        for (int y = 0; y < n; y++) for (int x = 0; x < n; x++) {
            int r = y / k - 4, c = x / k - 4;
            px[y * n + x] = r >= 0 && c >= 0 && r < m.length && c < m.length && m[r][c] ? Color.BLACK : Color.WHITE;
        }
        return Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888);
    }

    // ---- What the page offers. Called from the threads of the server. ----

    @Override public List<ShareServer.Item> items() {
        List<ShareServer.Item> l = new ArrayList<>();
        for (Recording r : Recording.all(getApplicationContext())) {
            if (RecordService.isActive(r.dir) || r.paused() || r.parts("video").isEmpty()) continue;
            ShareServer.Item i = new ShareServer.Item();
            i.id = r.dir.getName();
            i.title = r.title;
            i.about = new SimpleDateFormat("d MMMM yyyy HH:mm", Locale.FRENCH).format(new Date(r.started)) + (r.durationMs > 0 ? " · " + Text.clock(r.durationMs) : "") + " · " + Text.size(r.bytes);
            l.add(i);
        }
        return l;
    }

    @Override public void prepare(String id) {
        Recording r = Recording.byId(getApplicationContext(), id);
        if (r == null) return;
        synchronized (progress) {
            Integer now = progress.get(id);
            if (now != null && now >= 0 && now < ShareServer.READY) return;
            progress.put(id, 0);
        }
        App.SLOW.execute(() -> {
            try {
                Remux.mp4(r, new Remux.Progress() {
                    @Override public void on(int percent) { progress.put(id, percent); }
                    @Override public boolean cancelled() { return !open; }
                });
                progress.put(id, ShareServer.READY);
            } catch (IOException | RuntimeException e) {
                problems.put(id, Library.explain(e));
                progress.put(id, ShareServer.FAILED);
            }
        });
    }

    @Override public int progress(String id) {
        Integer n = progress.get(id);
        return n == null ? ShareServer.FAILED : n;
    }

    @Override public String problem(String id) { return problems.get(id); }

    @Override public ShareServer.Content open(String id, boolean original) {
        Recording r = Recording.byId(getApplicationContext(), id);
        if (r == null || RecordService.isActive(r.dir) || !original && !Remux.ready(r)) return null;
        List<File> v = r.parts("video");
        if (v.isEmpty()) return null;
        ShareServer.Content c = new ShareServer.Content();
        c.file = v.get(0);
        c.name = Exporter.name(r, c.file);
        c.type = Exporter.mime(c.file.getName());
        return c;
    }
}
