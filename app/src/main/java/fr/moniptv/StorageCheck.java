package fr.moniptv;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.os.Environment;
import android.widget.ScrollView;
import android.widget.TextView;
import fr.moniptv.core.Leftovers;
import fr.moniptv.core.Text;
import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Tells what fills each drive, and removes what interrupted work left behind. */
final class StorageCheck {
    private static final class Drive {
        Places.Place place;
        long total, free, shown, unfinished, waiting, copies, others, unseen;
        int count, cut;
        List<Leftovers.Item> left = new ArrayList<>(), fragments = new ArrayList<>();
        final List<String> names = new ArrayList<>();
        /** The drive as a whole could not be listed. */
        boolean closed;
        /** Some folders of it could not. */
        boolean hidden;
    }

    private StorageCheck() {}

    /** Folders that are being written to. */
    private static Set<String> busy() {
        Set<String> s = RecordService.folders();
        s.addAll(CompressService.folders());
        File m = Recording.moving;
        if (m != null) s.add(m.getPath());
        return s;
    }

    /** What is never of any use again goes away by itself. Reads the disk. */
    static void tidy() {
        long now = System.currentTimeMillis();
        for (Places.Place p : Places.all(App.me)) if (!p.locked) for (File f : p.folders())
            for (Leftovers.Item i : Leftovers.in(f, busy(), now))
                if (i.kind == Leftovers.TEMPORARY || i.kind == Leftovers.RECEIVED && now - i.last > 7L * 24 * 3600 * 1000) Leftovers.delete(i.file, f);
    }

    private static Drive check(Places.Place p) {
        Drive d = new Drive();
        d.place = p;
        File at = p.root != null ? p.root : p.dir;
        d.total = at.getTotalSpace();
        d.free = at.getFreeSpace();
        long ours = 0;
        if (!p.locked) for (File f : p.folders()) {
            d.left.addAll(Leftovers.in(f, busy(), System.currentTimeMillis()));
            ours += Leftovers.size(f).bytes;
            File[] l = f.listFiles();
            if (l != null) for (File x : l) {
                Recording r = x.isDirectory() ? Recording.read(x) : null;
                if (r == null) continue;
                long n = Leftovers.size(x).bytes;
                d.shown += n;
                d.count++;
                d.waiting += r.small;
                if (!Recorded.whole(r) && !RecordService.isActive(x)) { d.unfinished += n; d.cut++; }
            }
        }
        Collections.sort(d.left, (a, b) -> Long.compare(b.bytes, a.bytes));
        if (!p.removable) {
            d.copies = Leftovers.size(new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "Mon IPTV")).bytes;
            return d;
        }
        File[] top = p.root == null ? null : p.root.listFiles();
        d.closed = top == null || Places.canAsk();
        List<Object[]> l = new ArrayList<>();
        long seen = 0;
        if (top != null) for (File f : top) {
            Leftovers.Size s = Leftovers.size(f);
            d.hidden |= s.hidden;
            long mine = 0;
            for (File x : p.folders()) if (x.getPath().startsWith(f.getPath() + "/")) mine += Leftovers.size(x).bytes;
            seen += s.bytes;
            if (s.bytes - mine > 20_000_000) l.add(new Object[] {s.bytes - mine, f.getName()});
        }
        d.fragments = p.root == null ? d.fragments : Leftovers.fragments(p.root);
        long broken = Leftovers.total(d.fragments);
        // Without permission Android may show a part of the drive, or nothing: our own folders are known all the same.
        seen = Math.max(seen, ours + broken);
        d.others = Math.max(0, seen - ours - broken);
        Collections.sort(l, (a, b) -> Long.compare((Long) b[0], (Long) a[0]));
        for (Object[] o : l) if (d.names.size() < 5 && !String.valueOf(o[1]).toUpperCase(Locale.ROOT).matches("LOST\\.DIR|FOUND\\.\\d{3}")) d.names.add(o[1] + " : " + Text.size((Long) o[0]));
        long used = d.total - d.free;
        d.unseen = used - seen > Math.max(300_000_000L, used / 30) ? used - seen : 0;
        return d;
    }

    private static String tell(Drive d) {
        StringBuilder b = new StringBuilder(d.place.label).append('\n');
        b.append(Text.size(d.total)).append(" au total, ").append(Text.size(d.free)).append(" libres\n\n");
        if (d.place.locked) return b.append("Android n'autorise pas encore Mon IPTV à lire ce support.\n").toString();
        b.append("• Enregistrements visibles : ").append(d.count).append(", soit ").append(Text.size(d.shown)).append('\n');
        if (d.cut > 0) b.append("   dont ").append(d.cut).append(" en pause ou sans doute incomplet").append(d.cut > 1 ? "s : " : " : ").append(Text.size(d.unfinished)).append(" (à trier dans « Enregistrements »)\n");
        if (d.waiting > 0) b.append("   dont versions compressées qui attendent ton choix : ").append(Text.size(d.waiting)).append('\n');
        b.append("• Restes cachés de Mon IPTV : ").append(d.left.isEmpty() ? "aucun" : d.left.size() + ", soit " + Text.size(Leftovers.total(d.left))).append('\n');
        if (d.copies > 0) b.append("• Copies dans la galerie vidéo : ").append(Text.size(d.copies)).append('\n');
        if (!d.fragments.isEmpty()) b.append("• Fragments de fichiers abîmés, rangés par le système : ").append(Text.size(Leftovers.total(d.fragments))).append('\n');
        if (d.others > 0) b.append("• Autres fichiers : ").append(Text.size(d.others)).append('\n');
        for (String s : d.names) b.append("   ").append(s).append('\n');
        if (d.unseen > 0) {
            b.append("• Place prise sans fichier visible : ").append(Text.size(d.unseen)).append('\n');
            b.append(d.closed ? "   Mon IPTV ne peut pas voir toute la clé. Autorise l'accès, puis relance le contrôle.\n"
                    : (d.hidden ? "   Ce sont des fichiers d'autres applications (dossier Android), ou une clé abîmée." : "   La clé est sans doute abîmée, souvent par un débranchement ou une écriture coupée.")
                    + " Sur un PC : clic droit sur la clé, Propriétés, Outils, Vérifier. Sinon, copie ce que tu veux garder, puis formate-la.\n");
        }
        return b.toString();
    }

    /** after: called on the main thread when something was removed or found again. unlock: asks Android for the whole drive. */
    static void show(Activity a, Runnable after, Runnable unlock) {
        List<Drive> drives = new ArrayList<>();
        Ui.busy(a, "Contrôle du stockage", p -> {
            tidy();
            for (Places.Place x : Places.all(App.me)) {
                if (p.cancelled()) throw new java.io.IOException("Contrôle annulé");
                p.say("Lecture de « " + x.label + " »…");
                drives.add(check(x));
            }
            StringBuilder b = new StringBuilder();
            // Drives first: they are what the person plugged in.
            for (int turn = 0; turn < 2; turn++) for (Drive d : drives) if (d.place.removable == (turn == 0)) b.append(b.length() > 0 ? "\n" : "").append(tell(d));
            return b.toString();
        }, s -> {
            List<Leftovers.Item> left = new ArrayList<>();
            boolean ask = false;
            for (Drive d : drives) {
                left.addAll(d.left);
                left.addAll(d.fragments);
                ask |= Places.canAsk() && (d.place.locked || d.closed && d.unseen > 0);
            }
            TextView t = Ui.text(a, s, 15, Ui.TEXT, false);
            t.setPadding(Ui.dp(a, 24), Ui.dp(a, 8), Ui.dp(a, 24), 0);
            ScrollView scroll = new ScrollView(a);
            scroll.addView(t);
            AlertDialog.Builder b = new AlertDialog.Builder(a).setTitle("Place utilisée").setView(scroll).setNegativeButton("Fermer", null);
            if (!left.isEmpty()) b.setPositiveButton("Nettoyer (" + Text.size(Leftovers.total(left)) + ")", (d, w) -> clean(a, drives, after, unlock));
            if (ask) b.setNeutralButton("Autoriser l'accès", (d, w) -> unlock.run());
            b.show();
        });
    }

    private static void clean(Activity a, List<Drive> drives, Runnable after, Runnable unlock) {
        Ui.Menu m = new Ui.Menu(a, "Restes à nettoyer");
        Runnable again = () -> { after.run(); show(a, after, unlock); };
        List<Leftovers.Item> ours = new ArrayList<>();
        List<Drive> from = new ArrayList<>();
        for (Drive d : drives) for (Leftovers.Item i : d.left) { ours.add(i); from.add(d); }
        if (ours.size() > 1) m.add("Tout supprimer : " + Text.size(Leftovers.total(ours)), () -> Ui.confirm(a, "Tout supprimer ?", ours.size() + " restes de Mon IPTV, soit " + Text.size(Leftovers.total(ours)) + ", seront effacés définitivement. Tes enregistrements visibles ne sont pas touchés.", "Supprimer", () -> delete(a, ours, from, again)));
        for (int n = 0; n < ours.size(); n++) {
            Leftovers.Item i = ours.get(n);
            Drive d = from.get(n);
            m.add(Text.size(i.bytes) + " · " + name(i) + " · " + d.place.label, () -> one(a, i, d, again));
        }
        for (Drive d : drives) for (Leftovers.Item i : d.fragments) m.add(Text.size(i.bytes) + " · Fragments (" + i.file.getName() + ") · " + d.place.label, () -> Ui.confirm(a, "Supprimer les fragments ?",
                "« " + i.file.getName() + " » contient des morceaux de fichiers que le système a retrouvés sur une clé abîmée. Ils peuvent venir de Mon IPTV, mais aussi de n'importe quel fichier de cette clé, comme des photos. S'il te manque des fichiers, regarde-les d'abord sur un PC.\n\n" + Text.size(i.bytes) + " seront effacés définitivement.",
                "Supprimer", () -> delete(a, Collections.singletonList(i), Collections.singletonList(d), again)));
        m.show();
    }

    private static String name(Leftovers.Item i) {
        String s = i.kind == Leftovers.LOST ? "Enregistrement sans fiche" : i.kind == Leftovers.RECEIVED ? "Envoi incomplet d'un téléphone" : "Fichier temporaire";
        return i.last > 0 ? s + " du " + new SimpleDateFormat("d MMM HH:mm", Locale.FRENCH).format(new Date(i.last)) : s;
    }

    private static void one(Activity a, Leftovers.Item i, Drive d, Runnable again) {
        Ui.Menu m = new Ui.Menu(a, name(i));
        // It may be a whole film whose description alone was lost.
        if (i.kind == Leftovers.LOST && i.bytes > 1_000_000) m.add("Remettre dans « Enregistrements » pour le regarder", () -> App.IO.execute(() -> {
            boolean ok = Recording.recover(i.file);
            Recorded.refresh();
            App.UI.post(() -> { say(ok ? "Remis dans « Enregistrements »" : "Impossible : aucune vidéo lisible, ou clé en lecture seule"); if (ok && !a.isDestroyed()) again.run(); });
        }));
        m.add("Supprimer", () -> Ui.confirm(a, "Supprimer ?", name(i) + ", " + Text.size(i.bytes) + ", sera effacé définitivement.", "Supprimer", () -> delete(a, Collections.singletonList(i), Collections.singletonList(d), again)));
        m.show();
    }

    private static void delete(Activity a, List<Leftovers.Item> l, List<Drive> from, Runnable again) {
        Ui.busy(a, "Nettoyage", p -> {
            long freed = 0;
            int failed = 0;
            for (int n = 0; n < l.size(); n++) {
                if (p.cancelled()) break;
                Leftovers.Item i = l.get(n);
                boolean used = busy().contains(i.file.getPath());
                boolean ok = false;
                if (!used) for (File root : i.kind == Leftovers.FRAGMENTS ? Collections.singletonList(from.get(n).place.root) : from.get(n).place.folders()) ok |= Leftovers.delete(i.file, root);
                if (ok) freed += i.bytes; else failed++;
                if (ok && i.kind == Leftovers.LOST) RecordService.forget(i.file.getName());
                p.on((n + 1) * 100 / l.size());
            }
            Recorded.refresh();
            return Text.size(freed) + " libérés" + (failed > 0 ? ". " + failed + " non supprimé" + (failed > 1 ? "s" : "") + " : la clé est peut-être en lecture seule ou abîmée." : "");
        }, s -> { say(s); again.run(); });
    }

    private static void say(String s) { android.widget.Toast.makeText(App.me, s, android.widget.Toast.LENGTH_LONG).show(); }
}
