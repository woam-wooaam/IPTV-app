package fr.moniptv;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.media.MediaMetadataRetriever;
import android.util.Base64;
import android.util.LruCache;
import android.view.View;
import android.widget.ImageView;
import fr.moniptv.core.Auth;
import fr.moniptv.core.Channel;
import fr.moniptv.core.DiskCache;
import fr.moniptv.core.Http;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Loads thumbnails, with a memory and a disk cache. A thumbnail has several sources, tried in order:
 * the playlist's own picture, the public logo database, then a picture taken from the video.
 */
final class Images {
    /** Longest side in pixels: rows, posters in the grid, pages. Stored files keep the largest. */
    static final int ROW = 180, POSTER = 340, PAGE = 500;
    private static final String FRAME = "frame:", RECORDING = "rec:", WIKI = "wiki:", NONE = "none:";
    private static final long MONTH = 30L * 24 * 3600 * 1000;
    private static final LruCache<String, Bitmap> MEMORY = new LruCache<String, Bitmap>(24 << 20) {
        @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
    };
    private static final Set<String> BROKEN = Collections.synchronizedSet(new HashSet<String>());
    private static final ThreadPoolExecutor POOL = new ThreadPoolExecutor(4, 4, 30, TimeUnit.SECONDS, new LinkedBlockingDeque<Runnable>(), r -> new Thread(() -> {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
        r.run();
    }, "images"));

    private static final long DEFAULT_LIMIT = 300;
    private static final DiskCache DISK = new DiskCache(limit() * 1_000_000, cache(), new File(App.me.getFilesDir(), "frames"));

    private Images() {}

    /** Megabytes allowed for downloaded pictures and pictures taken while playing. */
    static long limit() { return App.me.library.prefs().getLong("imageLimit", DEFAULT_LIMIT); }

    /** The three below use the disk: call them off the main thread. */
    static void setLimit(long megabytes) {
        App.me.library.prefs().edit().putLong("imageLimit", megabytes).apply();
        DISK.setLimit(megabytes * 1_000_000);
    }

    /** Frees memory; the pictures come back from the disk. */
    static void release() { MEMORY.evictAll(); }

    static long used() { return DISK.used(); }

    static void clear() {
        MEMORY.evictAll();
        BROKEN.clear();
        DISK.clear();
    }

    static void load(ImageView v, View placeholder, Channel c, int px) {
        if (c.url.startsWith("file:")) {
            String path = android.net.Uri.parse(c.url).getPath();
            load(v, placeholder, px, null, RECORDING + new File(path == null ? "" : path).getParent(), c.logo);
            return;
        }
        String frame = FRAME + frameFile(c.copies != null ? c.copies.get(0).url : c.episodes != null ? c.episodes.get(0).url : c.url).getPath();
        String found = c.type == Channel.LIVE ? "" : posters().getString(c.url, "");
        // Known not to have one: asked again after a month.
        boolean none = found.startsWith(NONE);
        boolean ask = c.work > 0 && c.type != Channel.LIVE && c.show == null && wikipedia() && (none ? System.currentTimeMillis() - Long.parseLong(found.substring(NONE.length())) > MONTH : found.isEmpty() || BROKEN.contains(found));
        load(v, placeholder, px, c.auth, c.logo, c.spareLogo, none ? "" : found, ask ? WIKI + c.work + " " + c.url : "", frame);
    }

    /** Whether Wikipedia may be asked for a poster that the provider does not give. */
    static boolean wikipedia() { return App.me.library.prefs().getBoolean("wikiPosters", true); }

    /** Wikipedia asks for one request at a time. */
    private static final Object ONE = new Object();

    private static Bitmap wiki(String s, int px) throws IOException {
        int at = s.indexOf(' ');
        String url;
        synchronized (ONE) { url = fr.moniptv.core.Details.poster(Integer.parseInt(s.substring(WIKI.length(), at))); }
        poster(s.substring(at + 1), url.isEmpty() ? NONE + System.currentTimeMillis() : url);
        return url.isEmpty() ? null : fetch(url, null, px);
    }

    /** Plain web pictures, best first. */
    static void load(ImageView v, View placeholder, String... urls) { load(v, placeholder, PAGE, null, urls); }

    private static SharedPreferences posters() { return App.me.getSharedPreferences("posters", Context.MODE_PRIVATE); }

    /** Gives the memory of a picture that is far from the screen back; load() brings it again. */
    static void drop(ImageView v, View placeholder) {
        v.setTag(null);
        show(v, placeholder, null);
    }

    /** Remembers the poster found for a film or series whose own picture is missing. */
    static void poster(String content, String url) { posters().edit().putString(content, url).apply(); }

    static void load(ImageView v, View placeholder, Recording r) {
        load(v, placeholder, ROW, null, RECORDING + r.dir.getPath(), r.logo);
    }

    /** placeholder stays visible until a picture is there. */
    private static void load(ImageView v, View placeholder, int px, Auth auth, String... sources) {
        StringBuilder t = new StringBuilder().append(px).append('\n');
        for (String s : sources) t.append(s).append('\n');
        String tag = t.toString();
        Bitmap ready = null;
        for (String s : sources) {
            if (s.isEmpty() || BROKEN.contains(s)) continue;
            ready = MEMORY.get(px + s);
            break; // a later source must not replace a better one that is still to load
        }
        if (ready == null && tag.equals(v.getTag()) && v.getDrawable() != null) return; // already showing the best one found
        v.setTag(tag);
        show(v, placeholder, ready);
        if (ready != null) return;
        POOL.execute(() -> {
            if (!tag.equals(v.getTag())) return; // scrolled away
            for (String s : sources) {
                if (s.isEmpty()) continue;
                Bitmap b = MEMORY.get(px + s);
                if (b == null) b = read(s, auth, px);
                if (b == null) continue;
                MEMORY.put(px + s, b);
                Bitmap done = b;
                App.UI.post(() -> { if (tag.equals(v.getTag())) show(v, placeholder, done); });
                return;
            }
        });
    }

    private static void show(ImageView v, View placeholder, Bitmap b) {
        v.setImageBitmap(b);
        if (b == null) v.setImageDrawable(null);
        placeholder.setVisibility(b == null ? View.VISIBLE : View.INVISIBLE);
    }

    private static Bitmap read(String s, Auth auth, int px) {
        try {
            if (s.startsWith(FRAME)) {
                File f = new File(s.substring(FRAME.length()));
                if (f.exists()) DiskCache.touch(f);
                return decode(f, px);
            }
            if (s.startsWith(RECORDING)) return recording(new File(s.substring(RECORDING.length())), px);
            if (BROKEN.contains(s)) return null;
            Bitmap b = s.startsWith(WIKI) ? wiki(s, px) : fetch(s, auth, px);
            if (b == null) BROKEN.add(s);
            return b;
        } catch (Http.StatusException e) {
            if (e.code < 500 && e.code != 429) BROKEN.add(s);
        } catch (IOException e) {
            // Network trouble: try again next time.
        } catch (RuntimeException | OutOfMemoryError e) {
            BROKEN.add(s);
        }
        return null;
    }

    private static File cache() { return new File(App.me.getCacheDir(), "logos"); }

    private static Bitmap fetch(String source, Auth auth, int px) throws IOException {
        if (source.startsWith("data:")) {
            int comma = source.indexOf(',');
            if (comma < 0 || !source.substring(0, comma).endsWith("base64")) return null;
            byte[] d = Base64.decode(source.substring(comma + 1), Base64.DEFAULT);
            return BitmapFactory.decodeByteArray(d, 0, d.length);
        }
        String url = Http.clean(source);
        if (!url.startsWith("http")) return null;
        File dir = cache();
        dir.mkdirs();
        File f = new File(dir, Integer.toHexString(source.hashCode()) + "_" + source.length());
        if (!f.exists()) {
            HttpURLConnection c = new Http(url.contains("wikimedia.org/") ? Http.CONTACT_AGENT : null, null, auth).open(url, -1, -1);
            byte[] d;
            try (InputStream in = c.getInputStream()) { d = Http.readAll(in, 6_000_000); } finally { c.disconnect(); }
            write(f, shrink(d));
            DISK.added(f);
        } else DiskCache.touch(f);
        Bitmap b = decode(f, px);
        if (b == null) f.delete();
        return b;
    }

    /** Posters are often far larger than they are shown: keep a small version. */
    private static byte[] shrink(byte[] d) {
        if (d.length < 150_000) return d;
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(d, 0, d.length, o);
        int side = Math.max(o.outWidth, o.outHeight), s = 1;
        if (side <= 0) return d;
        while (side / (s * 2) >= PAGE) s *= 2;
        o = new BitmapFactory.Options();
        o.inSampleSize = s;
        Bitmap b = BitmapFactory.decodeByteArray(d, 0, d.length, o);
        if (b == null) return d;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.WEBP, 85, out); // WebP keeps the transparency of logos
        return out.size() > 0 && out.size() < d.length ? out.toByteArray() : d;
    }

    private static void write(File f, byte[] d) throws IOException {
        File tmp = File.createTempFile("img", null, f.getParentFile());
        try (OutputStream o = new FileOutputStream(tmp)) { o.write(d); }
        if (!tmp.renameTo(f)) throw new IOException("Écriture impossible");
    }

    private static Bitmap decode(File f, int px) {
        if (!f.exists()) return null;
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getPath(), o);
        if (o.outWidth <= 1 || o.outHeight <= 1) return null; // not a picture, or an invisible dot
        int s = 1;
        while (Math.max(o.outWidth, o.outHeight) / (s * 2) >= px) s *= 2;
        o = new BitmapFactory.Options();
        o.inSampleSize = s;
        return BitmapFactory.decodeFile(f.getPath(), o);
    }

    // ---- Pictures taken from the video ----

    private static File frameFile(String url) {
        return new File(new File(App.me.getFilesDir(), "frames"), Integer.toHexString(url.hashCode()) + "_" + url.length() + ".jpg");
    }

    /** Where the player should store a picture of this content, or null when it already has a thumbnail. */
    static File wanted(Channel c) {
        if (c.url.startsWith("file:")) {
            String path = android.net.Uri.parse(c.url).getPath();
            File f = path == null ? null : new File(new File(path).getParentFile(), "thumb.jpg");
            return f == null || f.exists() ? null : f;
        }
        boolean own = !c.logo.isEmpty() && !BROKEN.contains(c.logo), spare = !c.spareLogo.isEmpty() && !BROKEN.contains(c.spareLogo);
        File f = frameFile(c.url);
        return own || spare || f.exists() ? null : f;
    }

    /** Returns false for a black or uniform picture (opening credits, no signal). */
    static boolean save(Bitmap b, File f) {
        int min = 255, max = 0;
        for (int y = 1; y < 12; y++) for (int x = 1; x < 16; x++) {
            int p = b.getPixel(b.getWidth() * x / 16, b.getHeight() * y / 12);
            int l = (Color.red(p) * 3 + Color.green(p) * 6 + Color.blue(p)) / 10;
            min = Math.min(min, l);
            max = Math.max(max, l);
        }
        if (max - min < 40) return false;
        f.getParentFile().mkdirs();
        File tmp = new File(f.getPath() + ".tmp");
        try (OutputStream o = new FileOutputStream(tmp)) { b.compress(Bitmap.CompressFormat.JPEG, 85, o); } catch (IOException e) { tmp.delete(); return false; }
        if (!tmp.renameTo(f)) return false;
        if (f.getParentFile().getName().equals("frames")) DISK.added(f); // thumbnails of recordings belong to the recording
        return true;
    }

    private static Bitmap recording(File dir, int px) {
        File thumb = new File(dir, "thumb.jpg");
        if (thumb.exists()) return decode(thumb, px);
        String key = RECORDING + dir.getPath();
        if (BROKEN.contains(key) || RecordService.isActive(dir)) return null;
        Recording r = Recording.read(dir);
        List<File> parts = r == null ? Collections.<File>emptyList() : r.parts("video");
        if (parts.isEmpty() || r.paused()) return null;
        BROKEN.add(key); // one attempt per session; the player can still add the picture later
        MediaMetadataRetriever m = new MediaMetadataRetriever();
        try {
            m.setDataSource(parts.get(0).getPath());
            for (long s : new long[] {60, 10, 2}) {
                Bitmap b = m.getFrameAtTime(s * 1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                if (b == null) continue;
                int w = Math.min(480, b.getWidth());
                Bitmap small = Bitmap.createScaledBitmap(b, w, Math.max(1, b.getHeight() * w / b.getWidth()), true);
                if (save(small, thumb)) return small;
            }
        } catch (RuntimeException e) {
            // This device cannot read the file that way: the channel logo is used instead.
        } finally {
            try { m.release(); } catch (Exception ignored) { }
        }
        return null;
    }
}
