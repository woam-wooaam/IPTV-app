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
import com.google.android.exoplayer2.mediacodec.MediaCodecInfo;
import com.google.android.exoplayer2.mediacodec.MediaCodecSelector;
import com.google.android.exoplayer2.mediacodec.MediaCodecUtil;
import java.util.ArrayList;
import java.util.List;

/**
 * Sound that does not depend on the device: Dolby, DTS and MPEG go through the bundled FFmpeg
 * decoders, the rest (AAC mostly) through Android. Compressed sound is never sent as it is to the
 * TV, because many TVs and boxes announce formats that they then play as silence.
 */
final class Decoders extends DefaultRenderersFactory {
    /** software: Android's own video decoders before the hardware ones. */
    Decoders(Context c, boolean software) {
        super(c);
        if (software) setMediaCodecSelector(new MediaCodecSelector() {
            @Override public List<MediaCodecInfo> getDecoderInfos(String mime, boolean secure, boolean tunneling) throws MediaCodecUtil.DecoderQueryException {
                List<MediaCodecInfo> first = new ArrayList<>(), rest = new ArrayList<>();
                for (MediaCodecInfo i : DEFAULT.getDecoderInfos(mime, secure, tunneling)) (i.name.startsWith("OMX.google.") || i.name.startsWith("c2.android.") ? first : rest).add(i);
                first.addAll(rest);
                return first;
            }
            @Override public MediaCodecInfo getPassthroughDecoderInfo() throws MediaCodecUtil.DecoderQueryException { return DEFAULT.getPassthroughDecoderInfo(); }
        });
        setEnableDecoderFallback(true);
    }

    @Override protected void buildAudioRenderers(Context context, int extensionRendererMode, MediaCodecSelector selector,
            DrmSessionManager<FrameworkMediaCrypto> drm, boolean playClearSamplesWithoutKeys, boolean enableDecoderFallback,
            AudioProcessor[] processors, Handler handler, AudioRendererEventListener listener, ArrayList<Renderer> out) {
        if (NativeGuard.avoided(NativeGuard.SOUND)) {
            super.buildAudioRenderers(context, EXTENSION_RENDERER_MODE_OFF, selector, drm, playClearSamplesWithoutKeys, enableDecoderFallback, processors, handler, listener, out);
            return;
        }
        out.add(new FfmpegAudioRenderer(handler, listener, processors));
        out.add(new MediaCodecAudioRenderer(context, selector, drm, playClearSamplesWithoutKeys, enableDecoderFallback, handler, listener,
                new DefaultAudioSink((AudioCapabilities) null, processors)));
    }
}
