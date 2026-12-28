/* Compression: the picture comes from the device's encoder, this reads what the source is and writes the new MP4 with the original sound. */
#include <jni.h>
#include <libavformat/avformat.h>
#include <string.h>

typedef struct { int width, height, rate, channels; } Found;
int remux_look(const char *in, Found *f);

#define TRACKS 8
#define US AV_TIME_BASE_Q

static int is_sound(const AVCodecParameters *p) { return p->codec_type == AVMEDIA_TYPE_AUDIO && p->sample_rate > 0 && p->channels > 0; }

static int open_source(const char *in, AVFormatContext **ic, int *video) {
  Found found[64];
  int ret;
  memset(found, 0, sizeof found);
  if ((ret = remux_look(in, found)) < 0) return ret;
  if ((ret = avformat_open_input(ic, in, NULL, NULL)) < 0) return ret;
  if ((ret = avformat_find_stream_info(*ic, NULL)) < 0) return ret;
  for (unsigned i = 0; i < (*ic)->nb_streams && i < 64; i++) {
    AVCodecParameters *p = (*ic)->streams[i]->codecpar;
    if (p->codec_type == AVMEDIA_TYPE_VIDEO && p->width == 0) { p->width = found[i].width; p->height = found[i].height; }
    if (p->codec_id == AV_CODEC_ID_AAC && p->sample_rate == 0) { p->sample_rate = found[i].rate; p->channels = found[i].channels; }
  }
  *video = -1;
  for (unsigned i = 0; i < (*ic)->nb_streams && *video < 0; i++)
    if ((*ic)->streams[i]->codecpar->codec_type == AVMEDIA_TYPE_VIDEO && !((*ic)->streams[i]->disposition & AV_DISPOSITION_ATTACHED_PIC)) *video = i;
  return *video < 0 ? AVERROR_STREAM_NOT_FOUND : 0;
}

static AVRational aspect(AVStream *s) {
  AVRational a = s->sample_aspect_ratio.num > 0 ? s->sample_aspect_ratio : s->codecpar->sample_aspect_ratio;
  return a.num > 0 && a.den > 0 ? a : (AVRational) {1, 1};
}

/* v: 0 width, 1 height, 2-3 pixel aspect, 4 frames per 1000 s, 5 length in us, 6 transfer function, 7 codec (1 H.264, 2 HEVC, 3 MPEG-2, 0 other),
   8 interlaced, 9 sound in bits per second, 10 sound tracks, 11 time of the first picture in us */
static int probe(const char *in, jlong *v) {
  AVFormatContext *ic = NULL;
  int video, ret = open_source(in, &ic, &video);
  if (ret < 0) { avformat_close_input(&ic); return ret; }
  AVStream *s = ic->streams[video];
  AVCodecParameters *p = s->codecpar;
  AVRational a = aspect(s), r = s->avg_frame_rate.num > 0 ? s->avg_frame_rate : s->r_frame_rate;
  v[0] = p->width; v[1] = p->height; v[2] = a.num; v[3] = a.den;
  v[4] = r.num > 0 && r.den > 0 ? av_rescale(r.num, 1000, r.den) : 0;
  v[5] = ic->duration > 0 ? ic->duration : 0;
  v[6] = p->color_trc;
  v[7] = p->codec_id == AV_CODEC_ID_H264 ? 1 : p->codec_id == AV_CODEC_ID_HEVC ? 2 : p->codec_id == AV_CODEC_ID_MPEG2VIDEO ? 3 : 0;
  v[8] = p->field_order > AV_FIELD_PROGRESSIVE;
  v[9] = v[10] = 0;
  v[11] = AV_NOPTS_VALUE;

  AVCodecParserContext *parser = av_parser_init(p->codec_id);
  AVCodecContext *cc = avcodec_alloc_context3(NULL);
  if (parser) parser->flags |= PARSER_FLAG_COMPLETE_FRAMES;
  if (cc) avcodec_parameters_to_context(cc, p);
  int64_t size[64] = {0}, first[64], last[64];
  int pictures = 0, fields = 0, left = 4000;
  AVPacket pkt;
  for (int i = 0; i < 64; i++) first[i] = AV_NOPTS_VALUE;
  while (left-- > 0 && pictures < 300 && av_read_frame(ic, &pkt) >= 0) {
    int i = pkt.stream_index;
    int64_t t = pkt.pts != AV_NOPTS_VALUE ? pkt.pts : pkt.dts;
    if (i == video) {
      if (v[11] == AV_NOPTS_VALUE && t != AV_NOPTS_VALUE) v[11] = av_rescale_q(t, s->time_base, US);
      pictures++;
      if (parser && cc) {
        uint8_t *o;
        int n;
        av_parser_parse2(parser, cc, &o, &n, pkt.data, pkt.size, pkt.pts, pkt.dts, 0);
        if (parser->field_order > AV_FIELD_PROGRESSIVE || parser->picture_structure == AV_PICTURE_STRUCTURE_TOP_FIELD || parser->picture_structure == AV_PICTURE_STRUCTURE_BOTTOM_FIELD) fields++;
      }
    } else if (i < 64 && t != AV_NOPTS_VALUE) {
      if (first[i] == AV_NOPTS_VALUE) first[i] = t;
      last[i] = t;
      size[i] += pkt.size;
    }
    av_packet_unref(&pkt);
  }
  if (fields * 2 > pictures) v[8] = 1;
  for (unsigned i = 0; i < ic->nb_streams && i < 64; i++) {
    AVCodecParameters *q = ic->streams[i]->codecpar;
    if (!is_sound(q)) continue;
    v[10]++;
    int64_t span = first[i] == AV_NOPTS_VALUE ? 0 : av_rescale_q(last[i] - first[i], ic->streams[i]->time_base, US);
    v[9] += q->bit_rate > 0 ? q->bit_rate : span > 0 ? av_rescale(size[i], 8000000, span) : 128000;
  }
  av_parser_close(parser);
  avcodec_free_context(&cc);
  avformat_close_input(&ic);
  return v[11] == AV_NOPTS_VALUE ? AVERROR_INVALIDDATA : 0;
}

typedef struct {
  AVFormatContext *in, *out;
  int map[64];
  int64_t base;            /* time of the first picture in the source, us */
  int64_t last[TRACKS];    /* last time written, in the units of each track */
  AVPacket sound;
  int held, ended, header;
  jlong count[2];
} Session;

static void destroy(Session *s) {
  if (!s) return;
  if (s->held) av_packet_unref(&s->sound);
  if (s->out) {
    if (s->out->pb) avio_closep(&s->out->pb);
    avformat_free_context(s->out);
  }
  avformat_close_input(&s->in);
  av_free(s);
}

static int start(Session *s, const char *in, const char *out, int hevc, int w, int h, const uint8_t *csd, int csd_size, int64_t base) {
  int video, ret, n = 1;
  if ((ret = open_source(in, &s->in, &video)) < 0) return ret;
  if ((ret = avformat_alloc_output_context2(&s->out, NULL, "mp4", out)) < 0) return ret;
  s->out->strict_std_compliance = FF_COMPLIANCE_EXPERIMENTAL; /* some sound formats */
  s->base = base;
  AVStream *o = avformat_new_stream(s->out, NULL), *v = s->in->streams[video];
  if (!o) return AVERROR(ENOMEM);
  AVCodecParameters *p = o->codecpar;
  p->codec_type = AVMEDIA_TYPE_VIDEO;
  p->codec_id = hevc ? AV_CODEC_ID_HEVC : AV_CODEC_ID_H264;
  p->codec_tag = hevc ? MKTAG('h', 'v', 'c', '1') : 0;
  p->width = w;
  p->height = h;
  p->extradata = av_mallocz(csd_size + AV_INPUT_BUFFER_PADDING_SIZE);
  if (!p->extradata) return AVERROR(ENOMEM);
  memcpy(p->extradata, csd, csd_size);
  p->extradata_size = csd_size;
  /* The new size is rounded: the pixel shape makes up for it, and keeps old 4:3 or 16:9 material right. */
  AVRational a = aspect(v), shape;
  av_reduce(&shape.num, &shape.den, (int64_t) a.num * v->codecpar->width * h, (int64_t) a.den * v->codecpar->height * w, 4096);
  o->sample_aspect_ratio = p->sample_aspect_ratio = shape;
  o->time_base = (AVRational) {1, 90000};
  s->last[0] = AV_NOPTS_VALUE;
  for (unsigned i = 0; i < s->in->nb_streams && i < 64; i++) {
    AVStream *is = s->in->streams[i];
    s->map[i] = -1;
    if (!is_sound(is->codecpar) || n >= TRACKS) { is->discard = AVDISCARD_ALL; continue; }
    AVStream *os = avformat_new_stream(s->out, NULL);
    if (!os) return AVERROR(ENOMEM);
    if ((ret = avcodec_parameters_copy(os->codecpar, is->codecpar)) < 0) return ret;
    os->codecpar->codec_tag = 0;
    os->time_base = is->time_base;
    os->disposition = is->disposition;
    av_dict_copy(&os->metadata, is->metadata, 0);
    s->last[n] = AV_NOPTS_VALUE;
    s->map[i] = n++;
  }
  if ((ret = avio_open(&s->out->pb, out, AVIO_FLAG_WRITE)) < 0) return ret;
  if ((ret = avformat_write_header(s->out, NULL)) < 0) return ret;
  s->header = 1;
  return 0;
}

static int put(Session *s, AVPacket *p, int o) {
  if (p->dts <= s->last[o] && s->last[o] != AV_NOPTS_VALUE) {
    p->dts = s->last[o] + 1;
    if (p->pts < p->dts) p->pts = p->dts;
  }
  s->last[o] = p->dts;
  p->stream_index = o;
  p->pos = -1;
  s->count[o ? 1 : 0]++;
  int ret = av_interleaved_write_frame(s->out, p);
  return ret < 0 ? ret : s->out->pb->error < 0 ? s->out->pb->error : 0;
}

/* Copies the sound up to this time of the source, in us. */
static int sound_until(Session *s, int64_t until) {
  while (!s->ended) {
    int ret;
    if (!s->held) {
      if ((ret = av_read_frame(s->in, &s->sound)) < 0) {
        s->ended = 1;
        return ret == AVERROR_EOF ? 0 : ret;
      }
      s->held = 1;
    }
    AVPacket *p = &s->sound;
    int o = p->stream_index < 64 ? s->map[p->stream_index] : -1;
    if (p->dts == AV_NOPTS_VALUE) p->dts = p->pts;
    if (p->pts == AV_NOPTS_VALUE) p->pts = p->dts;
    if (o < 0 || p->dts == AV_NOPTS_VALUE) { av_packet_unref(p); s->held = 0; continue; }
    AVRational from = s->in->streams[p->stream_index]->time_base;
    if (av_rescale_q(p->dts, from, US) > until) return 0;
    av_packet_rescale_ts(p, from, s->out->streams[o]->time_base);
    s->held = 0;
    ret = put(s, p, o);
    av_packet_unref(p);
    if (ret < 0) return ret;
  }
  return 0;
}

JNIEXPORT jint JNICALL Java_fr_moniptv_Compressor_probe(JNIEnv *env, jclass c, jstring in, jlongArray out) {
  jlong v[12] = {0};
  const char *i = (*env)->GetStringUTFChars(env, in, NULL);
  int r = i ? probe(i, v) : AVERROR(ENOMEM);
  if (i) (*env)->ReleaseStringUTFChars(env, in, i);
  (*env)->SetLongArrayRegion(env, out, 0, 12, v);
  return r;
}

/* Returns a session, or 0 with the error in result[0]. */
JNIEXPORT jlong JNICALL Java_fr_moniptv_Compressor_open(JNIEnv *env, jclass c, jstring in, jstring out, jboolean hevc, jint w, jint h, jbyteArray csd, jlong base, jlongArray result) {
  Session *s = av_mallocz(sizeof *s);
  const char *i = (*env)->GetStringUTFChars(env, in, NULL), *o = (*env)->GetStringUTFChars(env, out, NULL);
  jsize n = (*env)->GetArrayLength(env, csd);
  uint8_t *d = av_malloc(n + 1);
  int r = AVERROR(ENOMEM);
  if (s && i && o && d) {
    (*env)->GetByteArrayRegion(env, csd, 0, n, (jbyte *) d);
    r = start(s, i, o, hevc, w, h, d, n, base);
  }
  av_free(d);
  if (i) (*env)->ReleaseStringUTFChars(env, in, i);
  if (o) (*env)->ReleaseStringUTFChars(env, out, o);
  if (r < 0) { destroy(s); s = NULL; }
  jlong e = r;
  (*env)->SetLongArrayRegion(env, result, 0, 1, &e);
  return (jlong) (intptr_t) s;
}

/* time: us since the first picture of the source. */
JNIEXPORT jint JNICALL Java_fr_moniptv_Compressor_write(JNIEnv *env, jclass c, jlong session, jobject buffer, jint offset, jint size, jlong time, jboolean key) {
  Session *s = (Session *) (intptr_t) session;
  uint8_t *d = (*env)->GetDirectBufferAddress(env, buffer);
  AVPacket p;
  int r;
  if (!s || !d || size <= 0) return AVERROR(EINVAL);
  if ((r = sound_until(s, s->base + time)) < 0) return r;
  if ((r = av_new_packet(&p, size)) < 0) return r;
  memcpy(p.data, d + offset, size);
  p.pts = p.dts = av_rescale_q(s->base + time, US, s->out->streams[0]->time_base);
  if (key) p.flags |= AV_PKT_FLAG_KEY;
  r = put(s, &p, 0);
  av_packet_unref(&p);
  return r;
}

/* finish false: gives up. counts: pictures and sound packets written. */
JNIEXPORT jint JNICALL Java_fr_moniptv_Compressor_close(JNIEnv *env, jclass c, jlong session, jboolean finish, jlongArray counts) {
  Session *s = (Session *) (intptr_t) session;
  int r = 0, t;
  if (!s) return AVERROR(EINVAL);
  if (finish) {
    r = sound_until(s, INT64_MAX);
    t = av_write_trailer(s->out);
    if (r >= 0) r = t;
    t = avio_closep(&s->out->pb);
    if (r >= 0) r = t;
    (*env)->SetLongArrayRegion(env, counts, 0, 2, s->count);
  }
  destroy(s);
  return r < 0 ? r : 0;
}
