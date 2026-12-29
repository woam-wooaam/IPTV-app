package fr.moniptv;

import android.app.Activity;
import android.app.AlertDialog;
import android.widget.EditText;
import android.widget.FrameLayout;
import fr.moniptv.core.Leftovers;
import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Walks through the folders of a drive. Android's own explorer is missing on many TVs. */
final class FolderPicker {
    private FolderPicker() {}

    static void show(Activity a, Places.Place p, Ui.Pick<File> done) { open(a, p, p.top, done); }

    private static void open(Activity a, Places.Place p, File at, Ui.Pick<File> done) {
        App.IO.execute(() -> {
            File[] l = at.listFiles();
            List<File> dirs = new ArrayList<>();
            if (l != null) for (File f : l) if (f.isDirectory() && !hidden(f, at.equals(p.top))) dirs.add(f);
            Collections.sort(dirs, (x, y) -> x.getName().compareToIgnoreCase(y.getName()));
            App.UI.post(() -> {
                if (a.isFinishing() || a.isDestroyed()) return;
                boolean top = at.equals(p.top);
                Ui.Menu m = new Ui.Menu(a, Places.name(p, at));
                // The top of a drive is not offered: a folder of its own keeps the recordings apart.
                if (!top) m.add("✓  Enregistrer dans ce dossier", () -> done.on(at));
                m.add("+  Nouveau dossier ici", () -> create(a, p, at, done));
                if (!top) m.add("↑  Dossier précédent", () -> open(a, p, at.getParentFile(), done));
                for (File f : dirs) m.add("›  " + f.getName(), () -> open(a, p, f, done));
                if (l == null) toast("Android ne laisse pas lire ce dossier.");
                m.show();
            });
        });
    }

    /** Folders of the system, or made by this app for each recording. */
    private static boolean hidden(File f, boolean top) {
        String n = f.getName();
        return n.startsWith(".") || Leftovers.NAME.matcher(n).matches() || top && n.toUpperCase(Locale.ROOT).matches("ANDROID|LOST\\.DIR|FOUND\\.\\d{3}|SYSTEM VOLUME INFORMATION|\\$RECYCLE\\.BIN");
    }

    private static void create(Activity a, Places.Place p, File in, Ui.Pick<File> done) {
        EditText name = Ui.field(a, "Nom du dossier");
        FrameLayout box = new FrameLayout(a);
        box.setPadding(Ui.dp(a, 24), Ui.dp(a, 12), Ui.dp(a, 24), 0);
        box.addView(name);
        new AlertDialog.Builder(a).setTitle("Nouveau dossier").setView(box).setNegativeButton("Annuler", null).setPositiveButton("Créer", (d, w) -> {
            // Not accepted by FAT32 and exFAT.
            String n = name.getText().toString().replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", " ").trim().replaceAll("^\\.+|[. ]+$", "");
            if (n.isEmpty()) { toast("Donne un nom au dossier."); return; }
            App.IO.execute(() -> {
                File f = new File(in, n);
                boolean ok = f.isDirectory() || f.mkdir();
                App.UI.post(() -> { if (!ok) toast("Création impossible ici."); else if (!a.isFinishing() && !a.isDestroyed()) open(a, p, f, done); });
            });
        }).show();
    }

    private static void toast(String s) { android.widget.Toast.makeText(App.me, s, android.widget.Toast.LENGTH_LONG).show(); }
}
