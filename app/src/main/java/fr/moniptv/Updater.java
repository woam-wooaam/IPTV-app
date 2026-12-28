package fr.moniptv;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;
import fr.moniptv.core.Http;
import fr.moniptv.core.Text;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Updates from the releases of the GitHub repository. The app is native, so an update is a normal
 * Android installation: playlists, favourites and recordings are kept, and the person confirms it.
 */
public final class Updater extends BroadcastReceiver {
    private static final String REPOSITORY = "woam-wooaam/IPTV-app";
    /** Between two automatic checks. The button always asks: GitHub allows 60 requests an hour for each internet address. */
    private static final long QUIET = 6 * 3600_000L;
    private static final long MAX_APK = 200_000_000;

    private static final class Release { int code; String version, notes, url; long size; }

    /** Runs when Android reports on an installation. */
    @Override public void onReceive(Context c, Intent i) {
        int status = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = i.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null) c.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } else if (status != PackageInstaller.STATUS_SUCCESS && status != PackageInstaller.STATUS_FAILURE_ABORTED) {
            String why = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
            Toast.makeText(c, "Mise à jour refusée par Android" + (why == null ? "" : " : " + why), Toast.LENGTH_LONG).show();
        }
    }

    static PackageInfo installed(Context c) {
        try { return c.getPackageManager().getPackageInfo(c.getPackageName(), 0); } catch (PackageManager.NameNotFoundException e) { throw new IllegalStateException(e); }
    }

    /** asked: the person pressed the button, so every outcome gets an answer. */
    static void check(Activity a, boolean asked) {
        SharedPreferences prefs = App.me.library.prefs();
        long since = System.currentTimeMillis() - prefs.getLong("updateCheck", 0);
        if (!asked && since >= 0 && since < QUIET) return;
        prefs.edit().putLong("updateCheck", System.currentTimeMillis()).apply();
        App.IO.execute(() -> {
            Release r = null;
            String problem = null;
            try {
                r = latest();
            } catch (Http.StatusException e) {
                problem = e.code == 404 ? "Aucune version publiée, ou dépôt GitHub privé." : e.code == 403 || e.code == 429 ? "GitHub limite les demandes, réessaie dans une heure." : e.getMessage();
            } catch (IOException | JSONException | RuntimeException e) {
                problem = Library.explain(e);
            }
            Release found = r;
            String message = problem;
            App.UI.post(() -> {
                if (a.isFinishing() || a.isDestroyed()) return;
                if (message != null) { if (asked) toast(a, message); return; }
                if (found.code <= installed(a).versionCode) { if (asked) toast(a, "Tu as déjà la dernière version."); return; }
                if (!asked && prefs.getInt("updateSkipped", 0) == found.code) return;
                offer(a, found);
            });
        });
    }

    private static Release latest() throws IOException, JSONException {
        HttpURLConnection c = new Http(null, null).open("https://api.github.com/repos/" + REPOSITORY + "/releases/latest", -1, -1);
        JSONObject o;
        try (InputStream in = c.getInputStream()) { o = new JSONObject(new String(Http.readAll(in, 2_000_000), StandardCharsets.UTF_8)); } finally { c.disconnect(); }
        Release r = new Release();
        String tag = o.getString("tag_name");
        r.code = Text.buildNumber(tag);
        r.version = tag.startsWith("v") && tag.indexOf('-') > 1 ? tag.substring(1, tag.indexOf('-')) : tag;
        r.notes = o.optString("body", "").trim();
        JSONArray l = o.getJSONArray("assets");
        for (int i = 0; i < l.length(); i++) {
            JSONObject f = l.getJSONObject(i);
            if (f.getString("name").endsWith(".apk")) {
                r.url = f.getString("browser_download_url");
                r.size = f.optLong("size");
            }
        }
        if (r.code < 0 || r.url == null || !r.url.startsWith("https://")) throw new IOException("Version publiée incomplète");
        return r;
    }

    private static void offer(Activity a, Release r) {
        String notes = r.notes.length() > 1500 ? r.notes.substring(0, 1500) + "…" : r.notes;
        new AlertDialog.Builder(a).setTitle("Version " + r.version + " disponible")
                .setMessage((notes.isEmpty() ? "" : notes + "\n\n") + "Tes listes, favoris et enregistrements restent.")
                .setPositiveButton("Installer", (d, w) -> start(a, r))
                .setNegativeButton("Plus tard", null)
                .setNeutralButton("Ignorer cette version", (d, w) -> App.me.library.prefs().edit().putInt("updateSkipped", r.code).apply())
                .show();
    }

    private static void start(Activity a, Release r) {
        if (CompressService.running()) { toast(a, "Une compression est en cours : attends la fin ou annule-la pour installer la mise à jour."); return; }
        if (RecordService.running()) { toast(a, "Un enregistrement est en cours : mets tout en pause ou attends la fin pour installer la mise à jour."); return; }
        if (Build.VERSION.SDK_INT >= 26 && !a.getPackageManager().canRequestPackageInstalls()) {
            Ui.confirm(a, "Autorisation nécessaire", "Autorise Mon IPTV à installer des applications, puis relance la mise à jour depuis le menu des listes.", "Ouvrir les réglages", () -> {
                try {
                    a.startActivity(new Intent("android.settings.MANAGE_UNKNOWN_APP_SOURCES", Uri.parse("package:" + a.getPackageName())));
                } catch (ActivityNotFoundException e) { toast(a, "Réglage introuvable : cherche « sources inconnues » dans les réglages."); }
            });
            return;
        }
        LinearLayout box = Ui.box(a, true);
        int p = Ui.dp(a, 24);
        box.setPadding(p, p, p, p);
        TextView text = Ui.text(a, "Téléchargement…", 16, Ui.TEXT, false);
        ProgressBar bar = new ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        box.addView(text);
        box.addView(bar, Ui.margin(Ui.lp(-1, -2, 0), 0, Ui.dp(a, 12), 0, 0));
        boolean[] cancelled = {false};
        AlertDialog d = new AlertDialog.Builder(a).setTitle("Mise à jour").setView(box).setNegativeButton("Annuler", null).create();
        d.setCanceledOnTouchOutside(false);
        d.setOnDismissListener(x -> cancelled[0] = true);
        d.show();
        App.IO.execute(() -> {
            File f = new File(a.getCacheDir(), "update.apk");
            String problem = null;
            try {
                download(r, f, cancelled, n -> App.UI.post(() -> { bar.setProgress(n); text.setText("Téléchargement… " + n + " %"); }));
                if (!cancelled[0]) {
                    verify(a.getApplicationContext(), f, r.code);
                    install(a.getApplicationContext(), f);
                }
            } catch (IOException | RuntimeException e) {
                problem = Library.explain(e);
            } finally {
                f.delete();
            }
            String message = problem;
            App.UI.post(() -> {
                boolean stopped = cancelled[0];
                if (!a.isDestroyed() && d.isShowing()) d.dismiss();
                if (message != null && !stopped) toast(App.me, "Mise à jour impossible : " + message);
            });
        });
    }

    private static void download(Release r, File f, boolean[] cancelled, Ui.Pick<Integer> progress) throws IOException {
        HttpURLConnection c = new Http(null, null).open(r.url, -1, -1);
        try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(f)) {
            byte[] b = new byte[1 << 16];
            long n = 0;
            int k, last = -1;
            while (!cancelled[0] && (k = in.read(b)) > 0) {
                out.write(b, 0, k);
                n += k;
                if (n > MAX_APK) throw new IOException("fichier trop gros");
                int percent = r.size > 0 ? (int) Math.min(100, n * 100 / r.size) : 0;
                if (percent != last) progress.on(last = percent);
            }
            if (!cancelled[0] && r.size > 0 && n != r.size) throw new IOException("téléchargement incomplet");
        } finally { c.disconnect(); }
    }

    /** Refuses anything that is not a newer build of this app signed with the same key. */
    private static void verify(Context c, File apk, int code) throws IOException {
        PackageManager pm = c.getPackageManager();
        int flags = PackageManager.GET_SIGNATURES | (Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : 0);
        PackageInfo file = pm.getPackageArchiveInfo(apk.getPath(), flags), mine;
        try { mine = pm.getPackageInfo(c.getPackageName(), flags); } catch (PackageManager.NameNotFoundException e) { throw new IOException(e); }
        if (file == null) throw new IOException("fichier illisible");
        if (!c.getPackageName().equals(file.packageName)) throw new IOException("ce fichier est une autre application");
        Set<Signature> theirs = signers(file), ours = signers(mine);
        if (theirs.isEmpty() || ours.isEmpty() || !theirs.equals(ours)) throw new IOException("signature non reconnue, fichier refusé");
        if (file.versionCode <= mine.versionCode || file.versionCode != code) throw new IOException("numéro de version inattendu");
    }

    private static Set<Signature> signers(PackageInfo p) {
        Signature[] s = Build.VERSION.SDK_INT >= 28 && p.signingInfo != null ? p.signingInfo.getApkContentsSigners() : p.signatures;
        return s == null ? new HashSet<Signature>() : new HashSet<>(Arrays.asList(s));
    }

    private static void install(Context c, File f) throws IOException {
        PackageInstaller installer = c.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams p = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        p.setAppPackageName(c.getPackageName());
        int id = installer.createSession(p);
        try (PackageInstaller.Session s = installer.openSession(id)) {
            try (InputStream in = new FileInputStream(f); OutputStream out = s.openWrite("app", 0, f.length())) {
                byte[] b = new byte[1 << 16];
                int n;
                while ((n = in.read(b)) > 0) out.write(b, 0, n);
                s.fsync(out);
            }
            // Android adds the result to this intent, so it cannot be immutable; it only reaches this class.
            int mutable = Build.VERSION.SDK_INT >= 31 ? 0x02000000 : 0;
            s.commit(PendingIntent.getBroadcast(c, id, new Intent(c, Updater.class), PendingIntent.FLAG_UPDATE_CURRENT | mutable).getIntentSender());
        }
    }

    private static void toast(Context c, String s) { Toast.makeText(c.getApplicationContext(), s, Toast.LENGTH_LONG).show(); }
}
