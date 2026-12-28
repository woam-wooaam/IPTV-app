package fr.moniptv;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.SurfaceTexture;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLExt;
import android.opengl.EGLSurface;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.os.Handler;
import android.os.HandlerThread;
import android.view.Surface;
import com.google.android.exoplayer2.ext.ffmpeg.FfmpegLibrary;
import fr.moniptv.core.Shrink;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.List;

/** Encodes the picture of one file again, with the encoder of the device. The sound is copied as it is. */
final class Compressor {
    private static final String HEVC = "video/hevc", AVC = "video/avc";
    private static final int EGL_RECORDABLE = 0x3142;
    /** Without anything moving for this long, the codecs are stuck. */
    private static final long STUCK_NS = 60_000_000_000L;

    private static native int probe(String in, long[] out);
    private static native long open(String in, String out, boolean hevc, int w, int h, byte[] csd, long base, long[] result);
    private static native int write(long session, ByteBuffer b, int offset, int size, long time, boolean key);
    private static native int close(long session, boolean finish, long[] counts);

    static final class Source {
        int width, height;
        double fps;
        long ms, sound, first;
        boolean interlaced, hevc;
        /** Encoder of this device, and its format. */
        String encoder, mime;
        int align;
        List<Shrink.Option> options;
    }

    private Compressor() {}

    /** Reads what the file is and what this device can do with it. bytes: size of the whole recording. */
    static Source look(File in, long bytes) throws IOException {
        if (!FfmpegLibrary.isAvailable()) throw new IOException("Compression indisponible sur cet appareil");
        if (fr.moniptv.core.Pieces.of(in).size() > 1) throw new IOException("Fichier découpé pour ce stockage : déplace-le d'abord vers un autre (appui long, « Déplacer »), puis compresse-le");
        long[] v = new long[12];
        int r = probe(in.getPath(), v);
        if (r < 0) throw new IOException("Vidéo illisible (code " + r + ")");
        Source s = new Source();
        s.width = (int) v[0];
        s.height = (int) v[1];
        s.fps = v[4] > 0 ? v[4] / 1000.0 : 25;
        s.ms = v[5] / 1000;
        s.hevc = v[7] == 2;
        s.interlaced = v[8] == 1;
        s.sound = v[9];
        s.first = v[11];
        if (v[6] == 16 || v[6] == 18) throw new IOException("Film en HDR : la compression abîmerait ses couleurs");
        if (!encoder(s, HEVC) && !encoder(s, AVC)) throw new IOException("Cet appareil n'a pas d'encodeur vidéo adapté");
        s.options = Shrink.options(s.width, s.height, s.fps, bytes, s.ms, s.sound, s.mime.equals(HEVC), s.align);
        for (int i = s.options.size() - 1; i >= 0; i--) if (!fits(s, s.options.get(i))) s.options.remove(i);
        return s;
    }

    /** Encoders made of software are far too slow for a film. */
    private static boolean software(String name) {
        String n = name.toLowerCase(java.util.Locale.ROOT);
        return n.startsWith("omx.google.") || n.startsWith("c2.android.") || n.contains(".sw.") || n.contains("ffmpeg");
    }

    private static MediaCodecInfo.VideoCapabilities capabilities(MediaCodecInfo i, String mime) {
        for (String t : i.getSupportedTypes()) if (t.equalsIgnoreCase(mime)) {
            MediaCodecInfo.CodecCapabilities c = i.getCapabilitiesForType(t);
            for (int f : c.colorFormats) if (f == MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface) return c.getVideoCapabilities();
        }
        return null;
    }

    private static boolean encoder(Source s, String mime) {
        for (MediaCodecInfo i : new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
            if (!i.isEncoder() || software(i.getName())) continue;
            MediaCodecInfo.VideoCapabilities v = capabilities(i, mime);
            if (v == null) continue;
            s.encoder = i.getName();
            s.mime = mime;
            s.align = Math.max(2, Math.max(v.getWidthAlignment(), v.getHeightAlignment()));
            return true;
        }
        return false;
    }

    private static boolean fits(Source s, Shrink.Option o) {
        for (MediaCodecInfo i : new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()) if (i.getName().equals(s.encoder)) {
            MediaCodecInfo.VideoCapabilities v = capabilities(i, s.mime);
            return v != null && v.isSizeSupported(o.width, o.height);
        }
        return false;
    }

    /** Everything that must be given back, whatever happens. */
    private static final class Tools {
        MediaExtractor extractor;
        MediaCodec decoder, encoder;
        Screen screen;
        Surface target;
        long session;

        void release() {
            // Each may fail when the one before did: none may prevent the others.
            for (Runnable r : new Runnable[] {
                    () -> { if (session != 0) Compressor.close(session, false, new long[2]); },
                    () -> { if (decoder != null) decoder.release(); }, () -> { if (encoder != null) encoder.release(); },
                    () -> { if (screen != null) screen.release(); }, () -> { if (target != null) target.release(); },
                    () -> { if (extractor != null) extractor.release(); }}) {
                try { r.run(); } catch (RuntimeException ignored) { }
            }
        }
    }

    /** Slow: about the length of the film on some devices. wait: true while the device is needed for something else. */
    static void run(File in, File out, Source s, Shrink.Option o, Remux.Progress p, java.util.concurrent.Callable<Boolean> wait) throws IOException {
        Tools t = new Tools();
        try {
            encode(in, out, s, o, p, wait, t);
        } catch (MediaCodec.CodecException e) {
            throw new IOException("L'encodeur de cet appareil a échoué (" + e.getDiagnosticInfo() + ")", e);
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("Compression impossible sur cet appareil (" + e + ")", e);
        } finally { t.release(); }
    }

    private static void encode(File in, File out, Source s, Shrink.Option o, Remux.Progress p, java.util.concurrent.Callable<Boolean> wait, Tools t) throws Exception {
        MediaExtractor x = t.extractor = new MediaExtractor();
        x.setDataSource(in.getPath());
        MediaFormat from = null;
        for (int i = 0; i < x.getTrackCount() && from == null; i++) {
            MediaFormat f = x.getTrackFormat(i);
            if (!f.getString(MediaFormat.KEY_MIME).startsWith("video/")) continue;
            x.selectTrack(i);
            from = f;
        }
        if (from == null) throw new IOException("Android ne sait pas lire cette vidéo");
        refuseHdr(from);
        if (from.getString(MediaFormat.KEY_MIME).equals("video/dolby-vision")) throw new IOException("Film en Dolby Vision : la compression abîmerait ses couleurs");
        from.setInteger("priority", 1); // not in a hurry: a video that is playing goes first

        MediaFormat to = MediaFormat.createVideoFormat(s.mime, o.width, o.height);
        to.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        to.setInteger(MediaFormat.KEY_BIT_RATE, o.bitrate);
        to.setInteger(MediaFormat.KEY_FRAME_RATE, (int) Math.max(10, Math.round(s.fps)));
        to.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 4);
        to.setInteger("priority", 1);
        t.encoder = MediaCodec.createByCodecName(s.encoder);
        t.encoder.configure(to, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        t.target = t.encoder.createInputSurface();
        t.encoder.start();
        t.screen = new Screen(t.target, o.width, o.height, s.interlaced ? 1f / s.height : 0);
        t.decoder = MediaCodec.createDecoderByType(from.getString(MediaFormat.KEY_MIME));
        t.decoder.configure(from, t.screen.surface, null, 0);
        t.decoder.start();

        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        long first = Long.MIN_VALUE, end = 0, sent = -1, moved = System.nanoTime();
        int read = 0, drawn = 0, written = 0;
        boolean inDone = false, decoded = false, done = false;
        long[] counts = new long[2];
        while (!done) {
            if (p.cancelled()) throw new IOException("Compression annulée");
            while (wait.call() && !p.cancelled()) { Thread.sleep(300); moved = System.nanoTime(); }
            if (System.nanoTime() - moved > STUCK_NS) throw new IOException("La vidéo n'avance plus : cet appareil ne sait pas la compresser");

            if (!inDone) {
                int i = t.decoder.dequeueInputBuffer(0);
                if (i >= 0) {
                    ByteBuffer b = t.decoder.getInputBuffer(i);
                    int n = x.readSampleData(b, 0);
                    if (n < 0) {
                        t.decoder.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                        inDone = true;
                    } else {
                        long at = x.getSampleTime();
                        if (first == Long.MIN_VALUE) first = at;
                        end = Math.max(end, at - first);
                        t.decoder.queueInputBuffer(i, 0, n, at, 0);
                        x.advance();
                        read++;
                    }
                    moved = System.nanoTime();
                }
            }

            if (!decoded) {
                int i = t.decoder.dequeueOutputBuffer(info, 4000);
                if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) refuseHdr(t.decoder.getOutputFormat());
                else if (i >= 0) {
                    boolean last = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                    long at = info.presentationTimeUs - first;
                    boolean show = !(last && info.size == 0) && at > sent;
                    t.decoder.releaseOutputBuffer(i, show);
                    if (show) {
                        t.screen.draw(at);
                        sent = at;
                        if (drawn++ % 10 == 0) p.on((int) Math.min(99, at * 100 / Math.max(1, s.ms * 1000)));
                    }
                    if (last) {
                        t.encoder.signalEndOfInputStream();
                        decoded = true;
                    }
                    moved = System.nanoTime();
                }
            }

            while (true) {
                int i = t.encoder.dequeueOutputBuffer(info, decoded ? 4000 : 0);
                if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    if (t.session != 0) continue;
                    t.session = open(in.getPath(), out.getPath(), s.mime.equals(HEVC), o.width, o.height, header(t.encoder.getOutputFormat()), s.first, counts);
                    if (t.session == 0) throw new IOException("Écriture impossible (code " + counts[0] + ")");
                    continue;
                }
                if (i < 0) break;
                boolean last = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                if (info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                    if (t.session == 0) throw new IOException("Encodeur inattendu : en-tête manquant");
                    int r = write(t.session, t.encoder.getOutputBuffer(i), info.offset, info.size, info.presentationTimeUs, (info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0);
                    if (r < 0) throw new IOException(r == -28 ? "Stockage plein" : r == -27 ? "Fichier trop gros pour ce support" : "Écriture impossible (code " + r + ")");
                    written++;
                }
                t.encoder.releaseOutputBuffer(i, false);
                moved = System.nanoTime();
                if (last) { done = true; break; }
            }
        }
        if (t.session == 0) throw new IOException("Aucune image n'a été produite");
        long session = t.session;
        t.session = 0;
        int r = close(session, true, counts);
        if (r < 0) throw new IOException("Écriture impossible (code " + r + ")");

        // Never offer a file that lost something. Fields of an interlaced picture may be counted one by one.
        if (written < drawn * 98L / 100 || drawn < read * (s.interlaced ? 45L : 95L) / 100 || sent < end - 1_500_000 || end < (s.ms * 1000 - Math.max(0, s.first)) * 97 / 100 - 2_000_000)
            throw new IOException("Des images manquent dans le résultat (" + written + " sur " + read + ") : original gardé");
        p.on(100);
    }

    /** 6: HDR10, 7: HLG. */
    private static void refuseHdr(MediaFormat f) throws IOException {
        int c = f.containsKey("color-transfer") ? f.getInteger("color-transfer") : 0;
        if (c == 6 || c == 7) throw new IOException("Film en HDR : la compression abîmerait ses couleurs");
    }

    private static byte[] header(MediaFormat f) throws IOException {
        java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
        for (String k : new String[] {"csd-0", "csd-1", "csd-2"}) {
            ByteBuffer c = f.getByteBuffer(k);
            if (c == null) continue;
            c = c.duplicate();
            c.rewind();
            byte[] d = new byte[c.remaining()];
            c.get(d);
            b.write(d);
        }
        if (b.size() == 0) throw new IOException("Encodeur inattendu : en-tête manquant");
        return b.toByteArray();
    }

    // ---- From the decoder to the encoder, through the graphics chip, which also changes the size ----

    private static final class Screen implements SurfaceTexture.OnFrameAvailableListener {
        private static final String VERTEX = "uniform mat4 m; uniform float line; attribute vec4 p; attribute vec4 q; varying vec2 a; varying vec2 b; varying vec2 c;\n"
                + "void main() { gl_Position = p; a = (m * q).xy; vec2 d = (m * vec4(0.0, line, 0.0, 0.0)).xy; b = a + d; c = a - d; }";
        /** With line at 0 the three points are one. Otherwise neighbouring lines are mixed, which removes the combs of interlaced pictures. */
        private static final String FRAGMENT = "#extension GL_OES_EGL_image_external : require\nprecision highp float; uniform samplerExternalOES t; varying vec2 a; varying vec2 b; varying vec2 c;\n"
                + "void main() { gl_FragColor = texture2D(t, a) * 0.5 + (texture2D(t, b) + texture2D(t, c)) * 0.25; }";

        final Surface surface;
        private final EGLDisplay display;
        private final EGLContext context;
        private final EGLSurface window;
        private final SurfaceTexture texture;
        private final HandlerThread thread = new HandlerThread("compress-frames");
        private final Object lock = new Object();
        private final float[] matrix = new float[16];
        private final int program, matrixAt;
        /** The graphics chip reads these directly: they must live as long as it draws. */
        private final FloatBuffer[] kept = new FloatBuffer[2];
        private boolean fresh;

        Screen(Surface target, int w, int h, float line) throws IOException {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
            int[] v = new int[2], n = new int[1];
            if (display == EGL14.EGL_NO_DISPLAY || !EGL14.eglInitialize(display, v, 0, v, 1)) throw new IOException("Puce graphique indisponible");
            EGLConfig[] c = new EGLConfig[1];
            int[] want = {EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL_RECORDABLE, 1, EGL14.EGL_NONE};
            if (!EGL14.eglChooseConfig(display, want, 0, c, 0, 1, n, 0) || n[0] == 0) throw new IOException("Puce graphique incompatible");
            context = EGL14.eglCreateContext(display, c[0], EGL14.EGL_NO_CONTEXT, new int[] {EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
            window = EGL14.eglCreateWindowSurface(display, c[0], target, new int[] {EGL14.EGL_NONE}, 0);
            if (context == EGL14.EGL_NO_CONTEXT || window == EGL14.EGL_NO_SURFACE || !EGL14.eglMakeCurrent(display, window, window, context)) throw new IOException("Puce graphique incompatible (" + EGL14.eglGetError() + ")");

            program = GLES20.glCreateProgram();
            GLES20.glAttachShader(program, shader(GLES20.GL_VERTEX_SHADER, VERTEX));
            GLES20.glAttachShader(program, shader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT));
            GLES20.glLinkProgram(program);
            GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, n, 0);
            if (n[0] == 0) throw new IOException("Puce graphique incompatible (programme)");
            GLES20.glUseProgram(program);
            matrixAt = GLES20.glGetUniformLocation(program, "m");
            GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "line"), line);
            kept[0] = corners("p", -1, -1, 1, -1, -1, 1, 1, 1);
            kept[1] = corners("q", 0, 0, 1, 0, 0, 1, 1, 1);
            GLES20.glViewport(0, 0, w, h);

            GLES20.glGenTextures(1, n, 0);
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, n[0]);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
            texture = new SurfaceTexture(n[0]);
            thread.start(); // the listener needs a thread that is not the one waiting below
            texture.setOnFrameAvailableListener(this, new Handler(thread.getLooper()));
            surface = new Surface(texture);
        }

        private static int shader(int type, String code) throws IOException {
            int s = GLES20.glCreateShader(type);
            GLES20.glShaderSource(s, code);
            GLES20.glCompileShader(s);
            int[] ok = new int[1];
            GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0);
            if (ok[0] == 0) throw new IOException("Puce graphique incompatible (" + GLES20.glGetShaderInfoLog(s) + ")");
            return s;
        }

        private FloatBuffer corners(String name, float... xy) {
            FloatBuffer b = ByteBuffer.allocateDirect(xy.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
            b.put(xy).position(0);
            int at = GLES20.glGetAttribLocation(program, name);
            GLES20.glEnableVertexAttribArray(at);
            GLES20.glVertexAttribPointer(at, 2, GLES20.GL_FLOAT, false, 0, b);
            return b;
        }

        @Override public void onFrameAvailable(SurfaceTexture t) {
            synchronized (lock) { fresh = true; lock.notifyAll(); }
        }

        /** Waits for the picture that the decoder has just released, and hands it to the encoder. */
        void draw(long timeUs) throws IOException, InterruptedException {
            long limit = System.nanoTime() + 5_000_000_000L;
            synchronized (lock) {
                while (!fresh) {
                    long left = (limit - System.nanoTime()) / 1_000_000;
                    if (left <= 0) throw new IOException("Le décodeur ne donne pas d'image");
                    lock.wait(left);
                }
                fresh = false;
            }
            texture.updateTexImage();
            texture.getTransformMatrix(matrix);
            GLES20.glUniformMatrix4fv(matrixAt, 1, false, matrix, 0);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
            int e = GLES20.glGetError();
            if (e != 0) throw new IOException("Erreur de la puce graphique (" + e + ")");
            EGLExt.eglPresentationTimeANDROID(display, window, timeUs * 1000);
            if (!EGL14.eglSwapBuffers(display, window)) throw new IOException("L'encodeur refuse l'image (" + EGL14.eglGetError() + ")");
        }

        void release() {
            surface.release();
            texture.release();
            thread.quit();
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
            EGL14.eglDestroySurface(display, window);
            EGL14.eglDestroyContext(display, context);
            EGL14.eglReleaseThread();
        }
    }

    // ---- Check ----

    /** Compares pictures at three moments, 0 (same) to 255. -1 when Android cannot read one of the files that way. A black or green result is the usual failure. */
    static int difference(File a, File b, long ms) {
        MediaMetadataRetriever x = new MediaMetadataRetriever(), y = new MediaMetadataRetriever();
        int worst = -1;
        try {
            x.setDataSource(a.getPath());
            y.setDataSource(b.getPath());
            for (int part : new int[] {15, 50, 85}) {
                long at = ms * 10 * part;
                Bitmap p = x.getFrameAtTime(at, MediaMetadataRetriever.OPTION_CLOSEST), q = y.getFrameAtTime(at, MediaMetadataRetriever.OPTION_CLOSEST);
                if (p == null || q == null) return -1;
                p = Bitmap.createScaledBitmap(p, 32, 18, true);
                q = Bitmap.createScaledBitmap(q, 32, 18, true);
                long sum = 0;
                for (int i = 0; i < 32 * 18; i++) {
                    int c = p.getPixel(i % 32, i / 32), d = q.getPixel(i % 32, i / 32);
                    sum += Math.abs(Color.red(c) - Color.red(d)) + Math.abs(Color.green(c) - Color.green(d)) + Math.abs(Color.blue(c) - Color.blue(d));
                }
                worst = Math.max(worst, (int) (sum / (32 * 18 * 3)));
            }
            return worst;
        } catch (RuntimeException e) { return -1; } finally {
            try { x.release(); } catch (Exception ignored) { }
            try { y.release(); } catch (Exception ignored) { }
        }
    }
}
