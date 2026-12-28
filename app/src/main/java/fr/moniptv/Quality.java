package fr.moniptv;

import android.app.Activity;
import android.content.SharedPreferences;
import android.widget.Toast;
import com.google.android.exoplayer2.trackselection.DefaultTrackSelector;

/** Bandwidth: automatic, or limited by hand. For watching, it only matters when a stream comes in several qualities. */
final class Quality {
    private static final int[] HEIGHTS = {0, 2160, 1080, 720, 480};
    /** Bits per second for streams that do not say the size of their picture. */
    private static final int[] BITRATES = {0, 40_000_000, 12_000_000, 5_000_000, 2_000_000};
    /** Megabytes per second. 0: automatic, -1: no limit. */
    private static final int[] SPEEDS = {0, 1, 2, 4, 8, 15, -1};

    private Quality() {}

    private static SharedPreferences prefs() { return App.me.library.prefs(); }

    static DefaultTrackSelector.ParametersBuilder apply(DefaultTrackSelector.ParametersBuilder b) {
        int h = prefs().getInt("maxHeight", 0);
        for (int i = 1; i < HEIGHTS.length; i++) if (HEIGHTS[i] == h) return b.setMaxVideoSize(Integer.MAX_VALUE, h).setMaxVideoBitrate(BITRATES[i]);
        return b.setMaxVideoSize(Integer.MAX_VALUE, Integer.MAX_VALUE).setMaxVideoBitrate(Integer.MAX_VALUE);
    }

    /** Apart from what is watched. Until it is chosen, the older common setting goes on. */
    private static int recordChoice() { return prefs().getInt("recordHeight", prefs().getInt("maxHeight", 0)); }

    /** Automatic: 1080p, since 4K recordings fill a box quickly. */
    static int recordingHeight() { return recordChoice() == 0 ? 1080 : recordChoice(); }

    /** Bytes per second. Automatic: gives way to a video that is being watched. */
    static long recordingSpeed() {
        int s = prefs().getInt("recordSpeed", 0);
        if (s < 0) return 0;
        if (s > 0) return s * 1_000_000L;
        boolean watching = PlayerActivity.playing != null && !PlayerActivity.playing.startsWith("file:");
        return Ui.isTv(App.me) ? watching ? 2_000_000 : 4_000_000 : watching ? 5_000_000 : 15_000_000;
    }

    /** Films downloaded at the same time. One by default: many subscriptions allow a single connection. */
    static int downloads() { return Math.max(1, prefs().getInt("downloads", 1)); }

    private static String height(int h) { return h == 0 ? "Automatique" : h == 2160 ? "4K au plus" : h + "p au plus"; }
    private static String speed(int s) { return s == 0 ? "Automatique" : s < 0 ? "Sans limite" : s + " Mo/s au plus"; }

    static void choose(Activity a) {
        int h = prefs().getInt("maxHeight", 0), s = prefs().getInt("recordSpeed", 0);
        new Ui.Menu(a, "Débit et qualité")
                .add("Qualité pour regarder : " + height(h), () -> {
                    Ui.Menu m = new Ui.Menu(a, "Qualité pour regarder");
                    for (int v : HEIGHTS) m.add((v == h ? "✓  " : "") + height(v), () -> {
                        prefs().edit().putInt("maxHeight", v).apply();
                        Toast.makeText(a, "Valable pour les prochaines vidéos, si la chaîne propose plusieurs qualités.", Toast.LENGTH_LONG).show();
                    });
                    m.show();
                })
                .add("Qualité d'enregistrement : " + (recordChoice() == 0 ? "Automatique (1080p au plus)" : height(recordChoice())), () -> {
                    Ui.Menu m = new Ui.Menu(a, "Qualité d'enregistrement");
                    for (int v : HEIGHTS) m.add((v == recordChoice() ? "✓  " : "") + (v == 0 ? "Automatique (1080p au plus)" : height(v)), () -> {
                        prefs().edit().putInt("recordHeight", v).apply();
                        Toast.makeText(a, "Valable pour les prochains enregistrements, si la chaîne ou le film propose plusieurs qualités. Sinon, utilise « Compresser » après.", Toast.LENGTH_LONG).show();
                    });
                    m.show();
                })
                .add("Vitesse d'enregistrement : " + speed(s), () -> {
                    Ui.Menu m = new Ui.Menu(a, "Vitesse d'enregistrement des films");
                    for (int v : SPEEDS) m.add((v == s ? "✓  " : "") + speed(v), () -> prefs().edit().putInt("recordSpeed", v).apply());
                    m.show();
                })
                .add("Téléchargements en même temps : " + downloads(), () -> {
                    Ui.Menu m = new Ui.Menu(a, "Téléchargements en même temps");
                    for (int v = 1; v <= 3; v++) {
                        int n = v;
                        m.add((v == downloads() ? "✓  " : "") + (v == 1 ? "1, l'un après l'autre (conseillé)" : v + ", si ton abonnement le permet"), () -> {
                            prefs().edit().putInt("downloads", n).apply();
                            RecordService.pump();
                        });
                    }
                    m.show();
                }).show();
    }
}
