package fr.moniptv;

import android.content.Context;
import android.os.Build;
import android.os.Environment;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Where recordings can be stored: internal memory, SD cards, USB sticks and drives. */
final class Places {
    static final class Place {
        String label;
        File dir;
        /** Top of a removable drive, or null. */
        File root;
        /** Where the person can walk through the folders, or null. */
        File top;
        /** The folder that this app takes when none was chosen. */
        File usual;
        /** Other folders of this drive that earlier versions, or another permission, may have used. */
        final List<File> others = new ArrayList<>();
        boolean removable;
        /** The drive is there, but Android wants a permission first. */
        boolean locked;

        /** Every folder of recordings here, the one in use first. */
        List<File> folders() {
            List<File> l = new ArrayList<>(others);
            l.add(0, dir);
            return l;
        }

        boolean chosen() { return !dir.equals(usual); }

        private void other(File f) { if (!f.equals(dir) && !others.contains(f) && f.isDirectory()) others.add(f); }
    }

    private Places() {}

    /** Internal memory first. Reads the disk. */
    static List<Place> all(Context c) {
        List<Place> l = new ArrayList<>();
        List<File> own = new ArrayList<>();
        for (File f : c.getExternalFilesDirs("Enregistrements")) if (f != null) own.add(f);
        Place in = new Place();
        in.label = "Mémoire interne";
        in.dir = !own.isEmpty() && writable(own.get(0)) ? own.get(0) : new File(c.getFilesDir(), "Enregistrements");
        in.dir.mkdirs();
        in.other(new File(c.getFilesDir(), "Enregistrements"));
        if (!own.isEmpty()) in.other(own.get(0));
        l.add(in);
        List<StorageVolume> volumes = ((StorageManager) c.getSystemService(Context.STORAGE_SERVICE)).getStorageVolumes();
        for (StorageVolume v : volumes) {
            if (v.isPrimary() || !Environment.MEDIA_MOUNTED.equals(v.getState())) continue;
            File root = root(v);
            if (root == null) continue;
            Place p = new Place();
            String name = v.getDescription(c);
            p.label = name == null || name.isEmpty() ? "Support amovible" : name;
            p.removable = true;
            p.root = root;
            // The app's own folder needs no permission; many TV boxes only give it for some drives.
            for (File f : own) if (inside(f, root) && writable(f)) p.dir = f;
            if (p.dir == null) {
                p.dir = new File(root, "Mon IPTV/Enregistrements");
                p.locked = !writable(p.dir);
            }
            for (File f : own) if (inside(f, root)) p.other(f);
            p.other(new File(root, "Mon IPTV/Enregistrements"));
            p.other(new File(root, "Android/data/" + c.getPackageName() + "/files/Enregistrements"));
            l.add(p);
        }
        // Devices that do not list the drive above but still give a folder on it.
        for (int i = 1; i < own.size(); i++) {
            boolean seen = false;
            for (Place p : l) if (p.dir.equals(own.get(i)) || p.removable && inside(own.get(i), p.dir.getParentFile().getParentFile())) seen = true;
            if (seen || !writable(own.get(i))) continue;
            Place p = new Place();
            p.label = "Support amovible";
            p.dir = own.get(i);
            p.removable = true;
            String[] parts = p.dir.getPath().split("/");
            if (parts.length > 3 && parts[1].equals("storage")) p.root = new File("/storage/" + parts[2]);
            l.add(p);
        }
        String wanted = Recording.wanted();
        for (Place p : l) {
            p.usual = p.dir;
            p.top = p.removable ? p.root : Environment.getExternalStorageDirectory();
            if (p.top == null) continue;
            for (File f : chosen()) {
                if (!inside(f, p.top) || p.usual.equals(f)) continue;
                if (f.getPath().equals(wanted) && writable(f)) {
                    p.dir = f;
                    p.others.remove(f);
                    // The usual folder keeps what it holds.
                    if (!p.locked) p.other(p.usual);
                    p.locked = false;
                } else p.other(f); // chosen before: its recordings stay in the list
            }
        }
        return l;
    }

    /** Folders that were chosen by hand, now or before. */
    private static List<File> chosen() {
        List<File> l = new ArrayList<>();
        for (String s : App.me.library.prefs().getString("folders", "").split("\n")) if (!s.isEmpty()) l.add(new File(s));
        return l;
    }

    /** Recordings go to this folder from now on. */
    static void use(File dir, boolean chosen) {
        List<File> l = chosen();
        l.remove(dir);
        l.add(0, dir);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < l.size() && i < 30; i++) b.append(l.get(i).getPath()).append('\n');
        android.content.SharedPreferences.Editor e = App.me.library.prefs().edit().putString("volume", dir.getPath());
        // A usual folder is always looked at: only the others have to be remembered.
        if (chosen) e.putString("folders", b.toString());
        e.apply();
    }

    /** For the person: "Clé USB › Films". */
    static String name(Place p, File f) {
        if (p.top == null || !inside(f, p.top)) return p.label;
        return p.label + " › " + f.getPath().substring(p.top.getPath().length() + 1).replace("/", " › ");
    }

    /** Largest file for this folder, or 0: see Pieces.limit(). Reads a system file. */
    static long limit(File dir) {
        String path = dir.getPath();
        if (!path.startsWith("/storage/") || path.startsWith("/storage/emulated/") || path.startsWith("/storage/self/")) return 0;
        List<String> mounts = new ArrayList<>();
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader("/proc/self/mounts"))) {
            for (String l; (l = r.readLine()) != null;) mounts.add(l);
        } catch (IOException e) { /* unknown drive */ }
        return fr.moniptv.core.Pieces.limit(path.split("/")[2], mounts);
    }

    private static File root(StorageVolume v) {
        if (Build.VERSION.SDK_INT >= 30) return v.getDirectory();
        try { return new File((String) v.getClass().getMethod("getPath").invoke(v)); } catch (ReflectiveOperationException | RuntimeException e) { return null; }
    }

    private static boolean inside(File f, File root) { return f.getPath().startsWith(root.getPath() + "/"); }

    /** Really tries: the flags Android gives for drives are not reliable. */
    static boolean writable(File dir) {
        if (!dir.isDirectory() && !dir.mkdirs()) return false;
        try {
            File t = File.createTempFile("essai", null, dir);
            return t.delete();
        } catch (IOException e) { return false; }
    }

    /** Access to every file, which Android 11 and later ask for on some drives. */
    static boolean canAsk() { return Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager(); }
}
