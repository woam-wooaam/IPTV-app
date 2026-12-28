package fr.moniptv;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;
import java.util.List;

/** Lends one recording, read only, to the app chosen in the share sheet. */
public final class ShareProvider extends ContentProvider {
    static Uri uri(Recording r, File f) { return new Uri.Builder().scheme("content").authority("fr.moniptv.share").appendPath(r.dir.getName()).appendPath(f.getName()).build(); }

    /** Only media files of a recording: the names are compared with what is really there. */
    private Recording recording(Uri u) {
        List<String> p = u.getPathSegments();
        return p.size() == 2 ? Recording.byId(getContext(), p.get(0)) : null;
    }

    private static File file(Recording r, Uri u) {
        if (r != null) for (File f : r.parts("video")) if (f.getName().equals(u.getLastPathSegment())) return f;
        return null;
    }

    @Override public boolean onCreate() { return true; }
    @Override public String getType(Uri u) { return Exporter.mime(String.valueOf(u.getLastPathSegment())); }

    @Override public Cursor query(Uri u, String[] wanted, String where, String[] args, String order) {
        Recording r = recording(u);
        File f = file(r, u);
        MatrixCursor c = new MatrixCursor(wanted == null ? new String[] {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE} : wanted);
        if (f == null) return c;
        Object[] row = new Object[c.getColumnCount()];
        for (int i = 0; i < row.length; i++) row[i] = c.getColumnName(i).equals(OpenableColumns.DISPLAY_NAME) ? Exporter.name(r, f) : c.getColumnName(i).equals(OpenableColumns.SIZE) ? (Object) f.length() : null;
        c.addRow(row);
        return c;
    }

    @Override public ParcelFileDescriptor openFile(Uri u, String mode) throws FileNotFoundException {
        File f = file(recording(u), u);
        if (f == null || !mode.equals("r")) throw new FileNotFoundException();
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String w, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String w, String[] a) { return 0; }
}
