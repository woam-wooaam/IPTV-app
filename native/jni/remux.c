/* Repackages a recording (HLS index, MPEG-TS) into one MP4 file, without re-encoding. */
#include <jni.h>
#include <libavformat/avformat.h>
#include <libavutil/time.h>
#include <string.h>

#define MAX_STREAMS 8
#define SECOND 1000000LL

static int64_t *shared_get(JNIEnv *env, jlongArray a, jsize i, jlong *v) { (*env)->GetLongArrayRegion(env, a, i, 1, v); return (int64_t *) v; }

typedef struct { int width, height, rate, channels; } Found;

/* Picture size and AAC format, which FFmpeg only finds with decoders that this library does not include. */
int remux_look(const char *in, Found *f) {
  static const int rates[16] = {96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350};
  AVFormatContext *ic = NULL;
  AVCodecParserContext *parser[64] = {0};
  AVCodecContext *cc[64] = {0};
  AVPacket pkt;
  int ret = avformat_open_input(&ic, in, NULL, NULL), left = 5000, i;
  if (ret < 0) return ret;
  while (left-- > 0 && av_read_frame(ic, &pkt) >= 0) {
    i = pkt.stream_index;
    if (i < 64) {
      AVCodecParameters *p = ic->streams[i]->codecpar;
      if (p->codec_type == AVMEDIA_TYPE_VIDEO && f[i].width == 0) {
        if (!parser[i]) {
          parser[i] = av_parser_init(p->codec_id);
          cc[i] = avcodec_alloc_context3(NULL);
          if (parser[i]) parser[i]->flags |= PARSER_FLAG_COMPLETE_FRAMES;
          if (cc[i]) avcodec_parameters_to_context(cc[i], p);
        }
        if (parser[i] && cc[i]) {
          uint8_t *o;
          int n;
          av_parser_parse2(parser[i], cc[i], &o, &n, pkt.data, pkt.size, pkt.pts, pkt.dts, 0);
          f[i].width = parser[i]->width > 0 ? parser[i]->width : cc[i]->width;
          f[i].height = parser[i]->height > 0 ? parser[i]->height : cc[i]->height;
        }
      } else if (p->codec_id == AV_CODEC_ID_AAC && f[i].rate == 0 && pkt.size > 7 && pkt.data[0] == 0xFF && (pkt.data[1] & 0xF6) == 0xF0) {
        int c = (pkt.data[2] & 1) << 2 | pkt.data[3] >> 6;
        f[i].rate = rates[pkt.data[2] >> 2 & 15];
        f[i].channels = c == 7 ? 8 : c ? c : 2;
      }
    }
    av_packet_unref(&pkt);
    int missing = 0;
    for (i = 0; i < (int) ic->nb_streams && i < 64; i++) {
      AVCodecParameters *p = ic->streams[i]->codecpar;
      if (p->codec_type == AVMEDIA_TYPE_VIDEO && p->width == 0 && f[i].width == 0) missing = 1;
      if (p->codec_id == AV_CODEC_ID_AAC && p->sample_rate == 0 && f[i].rate == 0) missing = 1;
    }
    if (!missing && left < 4900) break;
  }
  for (i = 0; i < 64; i++) { av_parser_close(parser[i]); avcodec_free_context(&cc[i]); }
  avformat_close_input(&ic);
  return 0;
}

/* Microseconds that one packet lasts. */
static int64_t frame_length(const AVCodecParameters *p, int64_t known) {
  int samples = 0;
  if (p->codec_type == AVMEDIA_TYPE_VIDEO || p->sample_rate <= 0) return known > 0 ? known : 40000;
  switch (p->codec_id) {
    case AV_CODEC_ID_AAC: samples = 1024; break;
    case AV_CODEC_ID_AC3: samples = 1536; break;
    case AV_CODEC_ID_MP2: samples = 1152; break;
    case AV_CODEC_ID_MP3: samples = p->sample_rate >= 32000 ? 1152 : 576; break;
    default: return known > 0 ? known : 32000;
  }
  return av_rescale(samples, SECOND, p->sample_rate);
}

/* state: [0] milliseconds done, [1] set to 1 to cancel, [2] video packets, [3] sound packets.
   Returns 0, or a negative FFmpeg error. */
static int remux(JNIEnv *env, const char *in, const char *out, jlongArray state, int64_t speed) {
  AVFormatContext *ic = NULL, *oc = NULL;
  AVPacket pkt;
  int map[64], n = 0, ret, video, header = 0;
  int64_t last[MAX_STREAMS], shift[MAX_STREAMS], common = 0, done = 0, bytes = 0, begin = av_gettime_relative(), told = 0;
  jlong count[2] = {0, 0};
  Found found[64];

  memset(found, 0, sizeof found);
  if ((ret = remux_look(in, found)) < 0) goto end;

  if ((ret = avformat_open_input(&ic, in, NULL, NULL)) < 0) goto end;
  if ((ret = avformat_find_stream_info(ic, NULL)) < 0) goto end;
  if ((ret = avformat_alloc_output_context2(&oc, NULL, "mp4", out)) < 0) goto end;
  for (unsigned i = 0; i < ic->nb_streams && i < 64; i++) {
    AVCodecParameters *p = ic->streams[i]->codecpar;
    if (p->codec_type == AVMEDIA_TYPE_VIDEO && p->width == 0) { p->width = found[i].width; p->height = found[i].height; }
    if (p->codec_id == AV_CODEC_ID_AAC && p->sample_rate == 0) { p->sample_rate = found[i].rate; p->channels = found[i].channels; }
  }
  video = av_find_best_stream(ic, AVMEDIA_TYPE_VIDEO, -1, -1, NULL, 0);
  for (unsigned i = 0; i < ic->nb_streams && i < 64; i++) {
    AVCodecParameters *p = ic->streams[i]->codecpar;
    map[i] = -1;
    if (n >= MAX_STREAMS || !((int) i == video || (p->codec_type == AVMEDIA_TYPE_AUDIO && p->sample_rate > 0 && p->channels > 0))) continue;
    AVStream *s = avformat_new_stream(oc, NULL);
    if (!s) { ret = AVERROR(ENOMEM); goto end; }
    if ((ret = avcodec_parameters_copy(s->codecpar, p)) < 0) goto end;
    /* Apple devices only accept this name for HEVC. */
    s->codecpar->codec_tag = p->codec_id == AV_CODEC_ID_HEVC ? MKTAG('h', 'v', 'c', '1') : 0;
    s->time_base = ic->streams[i]->time_base;
    av_dict_copy(&s->metadata, ic->streams[i]->metadata, 0);
    last[n] = AV_NOPTS_VALUE;
    shift[n] = 0;
    map[i] = n++;
  }
  if (n == 0) { ret = AVERROR_STREAM_NOT_FOUND; goto end; }
  if ((ret = avio_open(&oc->pb, out, AVIO_FLAG_WRITE)) < 0) goto end;
  if ((ret = avformat_write_header(oc, NULL)) < 0) goto end;
  header = 1;

  while ((ret = av_read_frame(ic, &pkt)) >= 0) {
    int o = pkt.stream_index < 64 && pkt.stream_index < (int) ic->nb_streams ? map[pkt.stream_index] : -1;
    if (o < 0) { av_packet_unref(&pkt); continue; }
    AVStream *is = ic->streams[pkt.stream_index], *os = oc->streams[o];
    int64_t span = frame_length(os->codecpar, pkt.duration > 0 ? av_rescale_q(pkt.duration, is->time_base, AV_TIME_BASE_Q) : 0);
    int timed = pkt.dts != AV_NOPTS_VALUE || pkt.pts != AV_NOPTS_VALUE;
    if (!timed && last[o] == AV_NOPTS_VALUE) { av_packet_unref(&pkt); continue; }
    if (pkt.dts == AV_NOPTS_VALUE) pkt.dts = pkt.pts;
    if (pkt.pts == AV_NOPTS_VALUE) pkt.pts = pkt.dts;
    int64_t dts, pts;
    if (timed) {
      dts = av_rescale_q(pkt.dts, is->time_base, AV_TIME_BASE_Q);
      pts = av_rescale_q(pkt.pts, is->time_base, AV_TIME_BASE_Q);
    } else {
      /* MPEG-TS carries several sound frames under one time; the others follow it. */
      dts = pts = last[o] + span - shift[o];
    }
    if (last[o] == AV_NOPTS_VALUE) {
      shift[o] = common;
    } else if (dts + shift[o] < last[o] - SECOND || dts + shift[o] > last[o] + 3 * SECOND) {
      /* The clock jumps where the stream was cut. Picture and sound take the same correction, so they stay in step. */
      int64_t wanted = last[o] + 20000 - dts;
      if (llabs(wanted - common) > SECOND) common = wanted;
      shift[o] = common;
    }
    dts += shift[o];
    pts += shift[o];
    if (last[o] != AV_NOPTS_VALUE && dts <= last[o]) dts = last[o] + 1;
    int64_t length = av_rescale_q(span, AV_TIME_BASE_Q, os->time_base);
    int64_t d = av_rescale_q(dts, AV_TIME_BASE_Q, os->time_base), before = last[o] == AV_NOPTS_VALUE ? INT64_MIN : av_rescale_q(last[o], AV_TIME_BASE_Q, os->time_base);
    if (d <= before) { d = before + 1; dts = FFMAX(dts, av_rescale_q(d, os->time_base, AV_TIME_BASE_Q)); }
    last[o] = dts;
    pkt.dts = d;
    pkt.pts = FFMAX(d, av_rescale_q(pts, AV_TIME_BASE_Q, os->time_base));
    pkt.duration = length;
    pkt.pos = -1;
    pkt.stream_index = o;
    bytes += pkt.size;
    count[os->codecpar->codec_type == AVMEDIA_TYPE_VIDEO ? 0 : 1]++;
    if ((ret = av_interleaved_write_frame(oc, &pkt)) < 0) goto end;
    if (oc->pb->error < 0) { ret = oc->pb->error; goto end; }

    int64_t now = av_gettime_relative();
    if (now - told > 200000) {
      jlong v;
      told = now;
      done = FFMAX(done, dts - (ic->start_time == AV_NOPTS_VALUE ? 0 : ic->start_time));
      v = done / 1000;
      (*env)->SetLongArrayRegion(env, state, 0, 1, &v);
      if (*shared_get(env, state, 1, &v)) { ret = AVERROR_EXIT; goto end; }
      if (speed > 0) {
        int64_t due = bytes * SECOND / speed, passed = now - begin;
        if (due > passed) av_usleep(FFMIN(due - passed, SECOND));
      }
    }
  }
  if (ret == AVERROR_EOF) ret = 0;
end:
  if (header) {
    int r = av_write_trailer(oc);
    if (ret >= 0 && r < 0) ret = r;
  }
  if (oc && oc->pb) {
    int r = avio_closep(&oc->pb);
    if (ret >= 0 && r < 0) ret = r;
  }
  if (oc) avformat_free_context(oc);
  avformat_close_input(&ic);
  (*env)->SetLongArrayRegion(env, state, 2, 2, count);
  return ret;
}

JNIEXPORT jint JNICALL Java_fr_moniptv_Remux_run(JNIEnv *env, jclass c, jstring in, jstring out, jlongArray state, jlong speed) {
  const char *i = (*env)->GetStringUTFChars(env, in, NULL), *o = (*env)->GetStringUTFChars(env, out, NULL);
  int r = i && o ? remux(env, i, o, state, speed) : AVERROR(ENOMEM);
  if (i) (*env)->ReleaseStringUTFChars(env, in, i);
  if (o) (*env)->ReleaseStringUTFChars(env, out, o);
  return r;
}
