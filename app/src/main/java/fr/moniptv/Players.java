package fr.moniptv;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;
import fr.moniptv.core.Channel;
import fr.moniptv.core.History;
import java.io.File;
import java.net.MalformedURLException;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

/** Chooses which player shows a video: ours, or another app. */
final class Players {
    static final String AUTO = "auto", MAIN = "main", ANDROID = "android", OTHER = "other";
    static final int RESULT = 77;

    /** What the other app is playing, to keep its place when it tells where it stopped. */
    private static Channel sent, after;

    private Players() {}

    static String choice() { return App.me.library.prefs().getString("engine", AUTO); }

    static void open(Activity a, List<Channel> queue, int index, boolean restart) {
        Channel c = queue.get(index);
        String e = choice();
        if (e.equals(OTHER)) {
            Channel next = c.show != null && index + 1 < queue.size() && c.show.equals(queue.get(index + 1).show) ? queue.get(index + 1) : null;
            elsewhere(a, c, next, restart, null);
            return;
        }
        PlayerActivity.queue = queue;
        boolean simple = e.equals(ANDROID) || e.equals(AUTO) && NativeGuard.avoided(NativeGuard.ENGINE);
        a.startActivity(new Intent(a, simple ? SimplePlayerActivity.class : PlayerActivity.class).putExtra("index", index).putExtra("restart", restart));
    }

    static void elsewhere(Activity a, Channel c) { elsewhere(a, c, null, false, null); }

    /** next: following episode, or null. opened: runs once the other app has been started, or null. */
    static void elsewhere(Activity a, Channel c, Channel next, boolean restart, Runnable opened) {
        if (!c.url.startsWith("file:")) {
            launch(a, c, Uri.parse(c.url), "video/*", next, restart, opened);
            return;
        }
        String path = Uri.parse(c.url).getPath();
        Recording r = path == null ? null : Recording.read(new File(path).getParentFile());
        List<File> parts = r == null ? new ArrayList<File>() : r.parts("video");
        if (parts.isEmpty()) { Toast.makeText(App.me, "Enregistrement introuvable", Toast.LENGTH_LONG).show(); return; }
        if (parts.size() == fr.moniptv.core.Pieces.of(parts.get(0)).size() && r.parts("audio").isEmpty()) {
            launch(a, c, ShareProvider.uri(r, parts.get(0)), Exporter.mime(parts.get(0).getName()), next, restart, opened);
            return;
        }
        // Several pieces, or sound apart: other apps need one ordinary file.
        Ui.busy(a, "Préparation pour l'autre lecteur", p -> ShareProvider.uri(r, Remux.mp4(r, p)).toString(), s -> {
            Channel now = new Channel();
            now.name = c.name;
            now.logo = c.logo;
            now.type = c.type;
            now.url = String.valueOf(r.playUri()); // the conversion renamed it
            launch(a, now, Uri.parse(s), "video/mp4", next, restart, opened);
        });
    }

    private static Intent view(Uri u, String type) { return new Intent(Intent.ACTION_VIEW).setDataAndType(u, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION); }

    /** Apps that can play this. Android TV answers with a placeholder when there is none: it does not count. */
    private static List<ResolveInfo> apps(Intent i) {
        List<ResolveInfo> l = new ArrayList<>(), all = App.me.getPackageManager().queryIntentActivities(i, PackageManager.MATCH_DEFAULT_ONLY);
        for (ResolveInfo r : all) if (r.activityInfo.exported && !r.activityInfo.packageName.equals(App.me.getPackageName()) && !r.activityInfo.packageName.contains("frameworkpackagestubs")) l.add(r);
        return l;
    }

    private static void launch(Activity a, Channel c, Uri u, String type, Channel next, boolean restart, Runnable opened) {
        Intent i = view(u, type);
        List<ResolveInfo> l = apps(i);
        if (l.isEmpty()) { none(a); return; }
        String wanted = App.me.library.prefs().getString("external", "");
        for (ResolveInfo r : l) if (r.activityInfo.packageName.equals(wanted) || l.size() == 1) {
            start(a, i, r, c, next, restart, opened);
            return;
        }
        Ui.Menu m = new Ui.Menu(a, "Lire avec (choix mémorisé)");
        for (ResolveInfo r : l) m.add(name(r), () -> {
            App.me.library.prefs().edit().putString("external", r.activityInfo.packageName).apply();
            start(a, i, r, c, next, restart, opened);
        });
        m.show();
    }

    private static String name(ResolveInfo r) { return String.valueOf(r.loadLabel(App.me.getPackageManager())); }

    private static void start(Activity a, Intent i, ResolveInfo app, Channel c, Channel next, boolean restart, Runnable opened) {
        String pack = app.activityInfo.packageName;
        i.setClassName(pack, app.activityInfo.name).putExtra("title", c.name).putExtra("return_result", true);
        History.Entry e = c.type == Channel.LIVE && !c.url.startsWith("file:") || restart ? null : App.me.library.history.get(c.url);
        long at = e == null ? 0 : e.position;
        // VLC reads a long, MX Player and those that copy it an int.
        if (pack.startsWith("org.videolan")) i.putExtra("position", at).putExtra("from_start", at == 0); else i.putExtra("position", (int) at);
        List<String> h = new ArrayList<>();
        if (c.userAgent != null) { h.add("User-Agent"); h.add(c.userAgent); }
        if (c.referrer != null) { h.add("Referer"); h.add(c.referrer); }
        try {
            String secret = c.auth == null ? null : c.auth.headerFor(new URL(c.url));
            if (secret != null) { h.add("Authorization"); h.add(secret); }
        } catch (MalformedURLException x) { /* a local file */ }
        if (!h.isEmpty()) i.putExtra("headers", h.toArray(new String[0]));
        try {
            sent = c;
            after = next;
            a.startActivityForResult(i, RESULT);
            if (opened != null) opened.run();
        } catch (ActivityNotFoundException | SecurityException x) {
            sent = null;
            Toast.makeText(App.me, name(app) + " refuse de s'ouvrir. Choisis-en un autre dans « Lecteur vidéo ».", Toast.LENGTH_LONG).show();
        }
    }

    /** VLC and MX Player tell where they stopped; the others say nothing and the place stays as it was. True when it changed. */
    static boolean result(int code, Intent data) {
        if (code != RESULT) return false;
        Channel c = sent;
        sent = null;
        Bundle b = data == null ? null : data.getExtras();
        if (c == null || b == null || c.type == Channel.LIVE && !c.url.startsWith("file:")) return false;
        long at = number(b, "extra_position", "position"), length = number(b, "extra_duration", "duration");
        if (at <= 0 || length <= 0) return false;
        History history = App.me.library.history;
        history.update(c, Math.min(at, length), length, after);
        App.IO.execute(history::save);
        return true;
    }

    @SuppressWarnings("deprecation")
    private static long number(Bundle b, String one, String two) {
        try {
            Object v = b.containsKey(one) ? b.get(one) : b.get(two);
            return v instanceof Number ? ((Number) v).longValue() : 0;
        } catch (RuntimeException e) { return 0; } // the other app put something unreadable in its answer
    }

    private static void none(Activity a) {
        Ui.confirm(a, "Aucun lecteur externe", "Aucune application installée ne sait lire cette vidéo. VLC est gratuit.", "Voir VLC", () -> {
            for (String s : new String[] {"market://details?id=org.videolan.vlc", "https://play.google.com/store/apps/details?id=org.videolan.vlc"}) {
                try {
                    a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(s)));
                    return;
                } catch (ActivityNotFoundException | SecurityException e) { /* next one */ }
            }
            Toast.makeText(App.me, "Cherche « VLC » dans le magasin d'applications.", Toast.LENGTH_LONG).show();
        });
    }

    static void choose(Activity a) {
        String now = choice(), wanted = App.me.library.prefs().getString("external", "");
        Ui.Menu m = new Ui.Menu(a, "Lecteur vidéo");
        String[][] l = {{AUTO, "Automatique (conseillé)"}, {MAIN, "Lecteur complet"}, {ANDROID, "Lecteur Android (simple)"}};
        for (String[] e : l) m.add((e[0].equals(now) ? "✓  " : "") + e[1], () -> App.me.library.prefs().edit().putString("engine", e[0]).apply());
        List<ResolveInfo> apps = apps(view(Uri.parse("http://localhost/video.mp4"), "video/*"));
        for (ResolveInfo r : apps) {
            String pack = r.activityInfo.packageName;
            m.add((now.equals(OTHER) && (pack.equals(wanted) || apps.size() == 1) ? "✓  " : "") + "Lecteur externe : " + name(r), () -> App.me.library.prefs().edit().putString("engine", OTHER).putString("external", pack).apply());
        }
        if (apps.isEmpty()) m.add("Lecteur externe : aucun installé", () -> none(a));
        m.show();
    }
}
