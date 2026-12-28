package fr.moniptv;

import android.content.Context;
import android.os.Handler;
import com.google.android.exoplayer2.DefaultRenderersFactory;
import com.google.android.exoplayer2.Renderer;
import com.google.android.exoplayer2.audio.AudioCapabilities;
import com.google.android.exoplayer2.audio.AudioProcessor;
import com.google.android.exoplayer2.audio.AudioRendererEventListener;
import com.google.android.exoplayer2.audio.DefaultAudioSink;
import com.google.android.exoplayer2.audio.MediaCodecAudioRenderer;
import com.google.android.exoplayer2.drm.DrmSessionManager;
import com.google.android.exoplayer2.drm.FrameworkMediaCrypto;
import com.google.android.exoplayer2.ext.ffmpeg.FfmpegAudioRenderer;
import com.google.android.exoplayer2.mediacodec.MediaCodecSelector;
import java.util.ArrayList;

/**
 * Sound that does not depend on the device: Dolby, DTS and MPEG go through the bundled FFmpeg
 * decoders, the rest (AAC mostly) through Android. Compressed sound is never sent as it is to the
 * TV, because many TVs and boxes announce formats that they then play as silence.
 */
final class Decoders extends DefaultRenderersFactory {
    Decoders(Context c) {
        super(c);
        setEnableDecoderFallback(true);
    }

    @Override protected void buildAudioRenderers(Context context, int extensionRendererMode, MediaCodecSelector selector,
            DrmSessionManager<FrameworkMediaCrypto> drm, boolean playClearSamplesWithoutKeys, boolean enableDecoderFallback,
            AudioProcessor[] processors, Handler handler, AudioRendererEventListener listener, ArrayList<Renderer> out) {
        out.add(new FfmpegAudioRenderer(handler, listener, processors));
        out.add(new MediaCodecAudioRenderer(context, selector, drm, playClearSamplesWithoutKeys, enableDecoderFallback, handler, listener,
                new DefaultAudioSink((AudioCapabilities) null, processors)));
    }
}
