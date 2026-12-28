package fr.moniptv;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;
import fr.moniptv.core.Channel;
import java.util.List;

/** Chooses which player shows a video. */
final class Players {
    static final String AUTO = "auto", MAIN = "main", ANDROID = "android", OTHER = "other";

    private Players() {}

    static String choice() { return App.me.library.prefs().getString("engine", AUTO); }

    static void open(Activity a, List<Channel> queue, int index, boolean restart) {
        Channel c = queue.get(index);
        String e = choice();
        if (e.equals(OTHER) && !c.url.startsWith("file:")) {
            elsewhere(a, c);
            return;
        }
        PlayerActivity.queue = queue;
        boolean simple = e.equals(ANDROID) || e.equals(AUTO) && NativeGuard.avoided(NativeGuard.ENGINE);
        a.startActivity(new Intent(a, simple ? SimplePlayerActivity.class : PlayerActivity.class).putExtra("index", index).putExtra("restart", restart));
    }

    static void elsewhere(Activity a, Channel c) {
        try {
            a.startActivity(Intent.createChooser(new Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(c.url), "video/*"), c.name));
        } catch (ActivityNotFoundException x) { Toast.makeText(a, "Aucun autre lecteur vidéo sur cet appareil. VLC est gratuit sur le Play Store.", Toast.LENGTH_LONG).show(); }
    }

    static void choose(Activity a) {
        String now = choice();
        Ui.Menu m = new Ui.Menu(a, "Lecteur vidéo");
        String[][] l = {{AUTO, "Automatique (conseillé)"}, {MAIN, "Lecteur complet"}, {ANDROID, "Lecteur Android (simple)"}, {OTHER, "Autre application (VLC, par exemple)"}};
        for (String[] e : l) m.add((e[0].equals(now) ? "✓  " : "") + e[1], () -> App.me.library.prefs().edit().putString("engine", e[0]).apply());
        m.show();
    }
}
