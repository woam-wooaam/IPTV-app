package fr.moniptv;

import android.net.Uri;
import com.google.android.exoplayer2.C;
import com.google.android.exoplayer2.upstream.DataSource;
import com.google.android.exoplayer2.upstream.DataSpec;
import com.google.android.exoplayer2.upstream.TransferListener;
import fr.moniptv.core.Pieces;
import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Map;

/** Plays a recording that was cut for a FAT32 drive as one file. Everything else goes to the usual source. */
final class PiecesDataSource implements DataSource {
    private final DataSource usual;
    private Pieces.Reader pieces;
    private Uri uri;
    private long left;

    PiecesDataSource(DataSource usual) { this.usual = usual; }

    @Override public void addTransferListener(TransferListener l) { usual.addTransferListener(l); }

    @Override public long open(DataSpec d) throws IOException {
        String path = "file".equals(d.uri.getScheme()) ? d.uri.getPath() : null;
        if (path == null || Pieces.of(new File(path)).size() < 2) return usual.open(d);
        pieces = new Pieces.Reader(new File(path));
        uri = d.uri;
        left = d.length == C.LENGTH_UNSET ? pieces.length() - d.position : d.length;
        if (left < 0) throw new java.io.EOFException();
        pieces.seek(d.position);
        return left;
    }

    @Override public int read(byte[] b, int offset, int n) throws IOException {
        if (pieces == null) return usual.read(b, offset, n);
        if (n == 0) return 0;
        if (left == 0) return C.RESULT_END_OF_INPUT;
        int k = pieces.read(b, offset, (int) Math.min(n, left));
        if (k < 0) throw new java.io.EOFException();
        left -= k;
        return k;
    }

    @Override public Uri getUri() { return pieces == null ? usual.getUri() : uri; }
    @Override public Map<String, List<String>> getResponseHeaders() { return usual.getResponseHeaders(); }

    @Override public void close() throws IOException {
        Pieces.Reader p = pieces;
        pieces = null;
        if (p != null) p.close(); else usual.close();
    }
}
