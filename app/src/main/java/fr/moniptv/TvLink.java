package fr.moniptv;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.provider.Settings;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;
import fr.moniptv.core.Receiver;
import fr.moniptv.core.Sender;
import fr.moniptv.core.ShareServer;
import fr.moniptv.core.Text;
import java.io.File;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Recordings sent from the phone to the TV. The TV listens while the app is open on it. */
final class TvLink {
    private TvLink() {}

    /** Accepted phones: "phone:id" gives "secret name". On the phone, "tv:address" gives the secret. */
    private static SharedPreferences prefs() { return App.me.getSharedPreferences("link", Context.MODE_PRIVATE); }

    static String deviceName() {
        String n = Build.VERSION.SDK_INT >= 25 ? Settings.Global.getString(App.me.getContentResolver(), "device_name") : null;
        return n == null || n.trim().isEmpty() ? Build.MODEL : n.trim();
    }

    private static String hex(byte[] b, int n) {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < n; i++) s.append(String.format("%02x", b[i] & 255));
        return s.toString();
    }

    // ---- TV ----

    private static Receiver receiver;
    private static WifiManager.MulticastLock lock;
    private static Activity screen;
    private static boolean shown;
    private static final Runnable STOP = TvLink::stopWhenIdle;

    static boolean listens() { return prefs().getBoolean("listen", Ui.isTv(App.me)); }

    static void setListens(boolean on) {
        prefs().edit().putBoolean("listen", on).apply();
        if (on) start(); else stop();
    }

    /** Null when no screen of the app is visible. */
    static void screen(Activity a) {
        screen = a;
        shown = a != null;
        App.UI.removeCallbacks(STOP);
        if (shown && listens()) start(); else if (!shown) App.UI.postDelayed(STOP, 5000);
    }

    /** A transfer that is running goes on after the app has been left. */
    private static void stopWhenIdle() {
        if (shown || receiver == null) return;
        if (receiver.busy()) App.UI.postDelayed(STOP, 10000); else stop();
    }

    private static void start() {
        if (receiver != null) return;
        // Android may otherwise drop the questions that phones send to the whole network.
        WifiManager w = (WifiManager) App.me.getSystemService(Context.WIFI_SERVICE);
        if (lock == null && w != null) {
            lock = w.createMulticastLock("moniptv:link");
            lock.setReferenceCounted(false);
        }
        App.IO.execute(() -> {
            Receiver r;
            try { r = new Receiver(new Host()); } catch (IOException | RuntimeException e) { return; } // the port is taken: the TV stays silent
            App.UI.post(() -> {
                if (receiver != null || !shown || !listens()) { App.IO.execute(r::stop); return; }
                receiver = r;
                if (lock != null) lock.acquire();
            });
        });
    }

    private static void stop() {
        Receiver r = receiver;
        receiver = null;
        if (lock != null && lock.isHeld()) lock.release();
        if (r != null) App.IO.execute(r::stop);
    }

    private static final class Host implements Receiver.Host {
        @Override public String name() { return deviceName(); }

        @Override public String token(String phone) {
            String s = prefs().getString("phone:" + phone, null);
            return s == null ? null : s.split(" ", 2)[0];
        }

        @Override public void ask(String phone, String name, String code) {
            App.UI.post(() -> {
                Receiver r = receiver;
                if (r == null) return;
                if (screen == null || screen.isFinishing()) { r.answer(phone, false); return; }
                boolean[] yes = {false};
                new AlertDialog.Builder(screen).setTitle("Accepter les envois de « " + name + " » ?")
                        .setMessage("Ce téléphone veut envoyer des enregistrements sur cette TV.\n\nCode affiché sur le téléphone : " + code + "\n\nN'accepte que si le code est le même.")
                        .setPositiveButton("Accepter", (d, w) -> yes[0] = true).setNegativeButton("Refuser", null)
                        .setOnDismissListener(d -> r.answer(phone, yes[0])).show();
            });
        }

        @Override public void accepted(String phone, String name, String token) { prefs().edit().putString("phone:" + phone, token + " " + name).apply(); }
        @Override public File folder() { return Recording.target(App.me); }
        @Override public long limit(File dir) { return Places.limit(dir); }
        @Override public void started(String title, String from) { App.UI.post(() -> toast(from + " envoie « " + title + " »")); }

        @Override public void received(Receiver.Received f) throws IOException {
            Recording r = new Recording();
            r.title = f.title;
            r.logo = f.logo;
            r.started = f.started > 0 ? f.started : System.currentTimeMillis();
            r.durationMs = f.durationMs;
            r.bytes = f.size;
            r.dir = f.dir;
            r.save();
            File to = new File(f.dir.getParentFile().getParentFile(), new SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.ROOT).format(new Date()));
            if (!f.dir.renameTo(to)) throw new IOException("Rangement impossible");
            r.dir = to;
            App.UI.post(() -> {
                RecordService.changed();
                if (screen == null || screen.isFinishing() || PlayerActivity.playing != null) { toast("Reçu : " + r.title); return; }
                Activity a = screen;
                new AlertDialog.Builder(a).setTitle("Enregistrement reçu").setMessage("« " + r.title + " » (" + Text.size(r.bytes) + "), envoyé par " + f.from + ".")
                        .setPositiveButton("Lire", (d, w) -> MainActivity.play(a, r)).setNegativeButton("Plus tard", null).show();
            });
        }
    }

    /** Settings of the TV: listening, address, accepted phones. */
    static void settings(Activity a) {
        App.IO.execute(() -> {
            String address = ShareServer.address();
            App.UI.post(() -> {
                if (a.isFinishing() || a.isDestroyed()) return;
                boolean on = listens();
                Ui.Menu m = new Ui.Menu(a, on ? "Réception activée, adresse " + (address == null ? "inconnue (pas de réseau)" : address) : "Réception désactivée");
                m.add(on ? "Désactiver la réception" : "Recevoir des enregistrements d'un téléphone", () -> {
                    setListens(!on);
                    toast(on ? "Réception désactivée" : "Réception activée tant que l'application est ouverte");
                });
                for (Map.Entry<String, ?> e : prefs().getAll().entrySet()) {
                    if (!e.getKey().startsWith("phone:")) continue;
                    String[] v = String.valueOf(e.getValue()).split(" ", 2);
                    String name = v.length > 1 ? v[1] : "Téléphone";
                    m.add("Ne plus accepter « " + name + " »", () -> { prefs().edit().remove(e.getKey()).apply(); toast("« " + name + " » devra redemander l'autorisation"); });
                }
                m.show();
            });
        });
    }

    // ---- Phone ----

    private static String phoneId() {
        String id = prefs().getString("me", "");
        if (id.isEmpty()) {
            byte[] b = new byte[16];
            new SecureRandom().nextBytes(b);
            prefs().edit().putString("me", id = hex(b, 16)).apply();
        }
        return id;
    }

    /** Same recording, same key: the TV recognises a transfer that was cut. */
    private static String key(Recording r, File f) {
        try { return hex(MessageDigest.getInstance("SHA-256").digest((r.dir.getName() + "|" + r.title + "|" + f.getName() + "|" + f.length()).getBytes(java.nio.charset.StandardCharsets.UTF_8)), 16); } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    static void send(Activity a, List<Recording> l) {
        if (l.isEmpty()) { toast("Aucun enregistrement à envoyer."); return; }
        List<Sender.Tv> found = new ArrayList<>();
        Ui.busy(a, "Envoyer sur la TV", p -> {
            p.say("Recherche de la TV… Ouvre Mon IPTV sur la TV.");
            found.addAll(Sender.search());
            return "";
        }, s -> {
            Ui.Menu m = new Ui.Menu(a, found.isEmpty() ? "Aucune TV trouvée" : "Envoyer sur");
            for (Sender.Tv t : found) m.add(t.name + " (" + t.address + ")", () -> send(a, l, t));
            m.add("Chercher à nouveau", () -> send(a, l));
            m.add("Entrer l'adresse de la TV", () -> typeAddress(a, l));
            m.show();
        });
    }

    private static void typeAddress(Activity a, List<Recording> l) {
        LinearLayout box = Ui.box(a, true);
        int p = Ui.dp(a, 20);
        box.setPadding(p, p / 2, p, 0);
        box.addView(Ui.text(a, "Sur la TV : bouton des listes, puis « Réception depuis un téléphone ». L'adresse s'affiche en haut.", 14, Ui.MUTED, false));
        EditText e = Ui.field(a, "192.168.1.20");
        e.setInputType(android.text.InputType.TYPE_CLASS_PHONE);
        e.setText(prefs().getString("lastTv", ""));
        box.addView(e, Ui.margin(Ui.lp(-1, -2, 0), 0, p / 2, 0, 0));
        new AlertDialog.Builder(a).setTitle("Adresse de la TV").setView(box).setNegativeButton("Annuler", null).setPositiveButton("Continuer", (d, w) -> {
            String address = e.getText().toString().trim();
            if (!address.matches("\\d{1,3}(\\.\\d{1,3}){3}")) { toast("Adresse invalide"); return; }
            Sender.Tv[] t = {null};
            Ui.busy(a, "Envoyer sur la TV", q -> {
                q.say("Connexion à " + address + "…");
                t[0] = Sender.at(address, 4000);
                if (t[0] == null) throw new IOException("Pas de réponse à cette adresse. Ouvre Mon IPTV sur la TV et vérifie que les deux appareils sont sur le même réseau.");
                return "";
            }, s -> send(a, l, t[0]));
        }).show();
    }

    private static void send(Activity a, List<Recording> l, Sender.Tv tv) {
        Ui.busy(a, "Envoi vers « " + tv.name + " »", p -> {
            String secret = "tv:" + tv.name, code = String.format(Locale.ROOT, "%04d", new SecureRandom().nextInt(10000));
            Sender s = new Sender(tv, phoneId(), deviceName(), prefs().getString(secret, ""));
            Sender.Progress cancel = new Sender.Progress() {
                @Override public void sent(long b, long t) { }
                @Override public boolean cancelled() { return p.cancelled(); }
            };
            p.say("Réponds sur la TV.\n\nCode : " + code + "\n\nAccepte si la TV affiche le même.");
            prefs().edit().putString(secret, s.introduce(code, cancel)).putString("lastTv", tv.address).apply();
            int n = 0;
            for (Recording r : l) {
                n++;
                String head = (l.size() > 1 ? n + " sur " + l.size() + " : " : "") + "« " + r.title + " »\n";
                p.on(0);
                if (!Remux.ready(r)) p.say(head + "Préparation du MP4…");
                File f;
                try { f = Remux.mp4(r, p); } catch (IOException e) {
                    // Sound apart from the picture: nothing else than the MP4 makes sense. Otherwise the original file will do.
                    if (p.cancelled() || !r.parts("audio").isEmpty() || r.parts("video").size() != 1) throw e;
                    f = r.parts("video").get(0);
                }
                Sender.Item i = new Sender.Item();
                i.file = f;
                i.title = r.title;
                i.logo = r.logo;
                i.started = r.started;
                i.durationMs = r.durationMs;
                i.key = key(r, f);
                s.send(i, new Sender.Progress() {
                    private long since, from, told;
                    @Override public void sent(long done, long total) {
                        long now = System.currentTimeMillis();
                        if (since == 0) { since = now; from = done; }
                        if (now - told < 500 && done < total) return;
                        told = now;
                        p.on((int) (done * 100 / total));
                        long speed = now - since > 1000 ? (done - from) * 1000 / (now - since) : 0;
                        p.say(head + Text.size(done) + " sur " + Text.size(total) + (speed > 0 ? ", reste " + Text.clock((total - done) * 1000 / speed) : "") + "\nGarde l'application ouverte sur les deux appareils.");
                    }
                    @Override public boolean cancelled() { return p.cancelled(); }
                });
            }
            return l.size() > 1 ? l.size() + " enregistrements envoyés sur la TV" : "Envoyé sur la TV";
        }, TvLink::toast);
    }

    private static void toast(String s) { Toast.makeText(App.me, s, Toast.LENGTH_LONG).show(); }
}
