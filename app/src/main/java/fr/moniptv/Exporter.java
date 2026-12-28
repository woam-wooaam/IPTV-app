package fr.moniptv;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Copies a recording to the shared Movies folder, where other apps can see it. */
final class Exporter {
    private Exporter() {}

    static String mime(String file) {
        String ext = file.substring(file.lastIndexOf('.') + 1);
        return ext.equals("ts") ? "video/mp2ts" : ext.equals("mkv") ? "video/x-matroska" : ext.equals("avi") ? "video/avi" : ext.equals("aac") ? "audio/aac" : "video/mp4";
    }

    /** "Journal 2026-12-28 20h00.mp4" */
    static String name(Recording r, File f) {
        String n = r.title.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", " ").replaceAll("\\s+", " ").trim();
        if (n.length() > 80) n = n.substring(0, 80).trim();
        return (n.isEmpty() ? "Enregistrement" : n) + " " + new SimpleDateFormat("yyyy-MM-dd HH'h'mm", Locale.ROOT).format(new Date(r.started)) + f.getName().substring(f.getName().lastIndexOf('.'));
    }

    static String copy(Context c, Recording r) throws IOException {
        File first = r.parts("video").get(0);
        String name = name(r, first), mime = mime(name);
        if (mime.startsWith("audio")) throw new IOException("ce contenu est une radio, sans image");
        if (Build.VERSION.SDK_INT >= 29) {
            ContentResolver cr = c.getContentResolver();
            ContentValues v = new ContentValues();
            v.put("_display_name", name);
            v.put("mime_type", mime);
            v.put("relative_path", "Movies/Mon IPTV");
            v.put("is_pending", 1);
            Uri u = cr.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, v);
            if (u == null) throw new IOException("la galerie a refusé le fichier");
            boolean ok = false;
            try {
                OutputStream o = cr.openOutputStream(u);
                if (o == null) throw new IOException("écriture refusée");
                try { write(r, o); } finally { o.close(); }
                ok = true;
            } finally {
                if (!ok) cr.delete(u, null, null);
            }
            v = new ContentValues();
            v.put("is_pending", 0);
            cr.update(u, v, null, null);
        } else {
            File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "Mon IPTV");
            if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("dossier inaccessible");
            File f = new File(dir, name);
            try (OutputStream o = new FileOutputStream(f)) { write(r, o); }
            MediaScannerConnection.scanFile(c, new String[] {f.getPath()}, new String[] {mime}, null);
        }
        return "Movies/Mon IPTV";
    }

    private static void write(Recording r, OutputStream o) throws IOException {
        byte[] b = new byte[1 << 17];
        for (File f : r.parts("video")) {
            try (InputStream in = new FileInputStream(f)) {
                int n;
                while ((n = in.read(b)) > 0) o.write(b, 0, n);
            }
        }
    }
}
