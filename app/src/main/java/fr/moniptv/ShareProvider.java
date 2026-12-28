package fr.moniptv;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.ParcelFileDescriptor;
import android.os.ProxyFileDescriptorCallback;
import android.os.storage.StorageManager;
import android.provider.OpenableColumns;
import android.system.ErrnoException;
import android.system.OsConstants;
import fr.moniptv.core.Pieces;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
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
        for (int i = 0; i < row.length; i++) row[i] = c.getColumnName(i).equals(OpenableColumns.DISPLAY_NAME) ? Exporter.name(r, f) : c.getColumnName(i).equals(OpenableColumns.SIZE) ? (Object) Pieces.length(f) : null;
        c.addRow(row);
        return c;
    }

    @Override public ParcelFileDescriptor openFile(Uri u, String mode) throws FileNotFoundException {
        File f = file(recording(u), u);
        if (f == null || !mode.equals("r")) throw new FileNotFoundException();
        return Pieces.of(f).size() > 1 ? joined(f) : ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    /** Several pieces that look like one file to the other app. */
    private ParcelFileDescriptor joined(File first) throws FileNotFoundException {
        if (Build.VERSION.SDK_INT < 26) throw new FileNotFoundException("Android 8 nécessaire");
        HandlerThread t = new HandlerThread("pieces");
        t.start();
        Pieces.Reader in = new Pieces.Reader(first);
        try {
            return ((StorageManager) getContext().getSystemService(Context.STORAGE_SERVICE)).openProxyFileDescriptor(ParcelFileDescriptor.MODE_READ_ONLY, new ProxyFileDescriptorCallback() {
                @Override public long onGetSize() { return in.length(); }

                @Override public int onRead(long offset, int size, byte[] data) throws ErrnoException {
                    try {
                        in.seek(offset);
                        int got = 0;
                        while (got < size) {
                            int n = in.read(data, got, size - got);
                            if (n <= 0) break;
                            got += n;
                        }
                        return got;
                    } catch (IOException e) { throw new ErrnoException("read", OsConstants.EIO); }
                }

                @Override public void onRelease() {
                    try { in.close(); } catch (IOException ignored) { }
                    t.quitSafely();
                }
            }, new Handler(t.getLooper()));
        } catch (Exception e) {
            t.quitSafely();
            throw new FileNotFoundException(String.valueOf(e.getMessage()));
        }
    }

    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String w, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String w, String[] a) { return 0; }
}
