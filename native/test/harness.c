/* Calls libffmpeg.so the way ExoPlayer does, through a minimal fake JNI environment.
   harness <lib> <decoder> <packets.bin: [u32 size][bytes]...> <out.pcm> */
#include <dlfcn.h>
#include <jni.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
static const char *JNICALL chars(JNIEnv *e, jstring s, jboolean *c) { return (const char *) s; }
static void JNICALL freechars(JNIEnv *e, jstring s, const char *c) {}
static void *JNICALL address(JNIEnv *e, jobject b) { return b; }
static struct JNINativeInterface_ fn;
#define P "Java_com_google_android_exoplayer2_ext_ffmpeg_FfmpegDecoder_"
int main(int n, char **a) {
  void *h = dlopen(a[1], RTLD_NOW); if (!h) { puts(dlerror()); return 1; }
  fn.GetStringUTFChars = chars; fn.ReleaseStringUTFChars = freechars; fn.GetDirectBufferAddress = address;
  JNIEnv e = &fn;
  jlong (*init)(JNIEnv *, jobject, jstring, jbyteArray, jboolean, jint, jint) = dlsym(h, P "ffmpegInitialize");
  jint (*dec)(JNIEnv *, jobject, jlong, jobject, jint, jobject, jint) = dlsym(h, P "ffmpegDecode");
  jint (*ch)(JNIEnv *, jobject, jlong) = dlsym(h, P "ffmpegGetChannelCount"), (*sr)(JNIEnv *, jobject, jlong) = dlsym(h, P "ffmpegGetSampleRate");
  void (*rel)(JNIEnv *, jobject, jlong) = dlsym(h, P "ffmpegRelease");
  jlong c = init(&e, 0, (jstring) a[2], 0, 0, -1, -1); if (!c) { puts("init failed"); return 1; }
  FILE *f = fopen(a[3], "rb"), *o = fopen(a[4], "wb"); unsigned s; int packets = 0, bad = 0; long total = 0; static char out[1 << 20];
  while (fread(&s, 4, 1, f) == 1) { char *b = calloc(1, s + 64); if (fread(b, 1, s, f) != s) break; int r = dec(&e, 0, c, (jobject) b, s, (jobject) out, sizeof out); if (r < 0) bad++; else { fwrite(out, 1, r, o); total += r; } packets++; free(b); }
  printf("%s: %d ch %d Hz, %d packets, %d errors, %ld bytes\n", a[2], ch(&e, 0, c), sr(&e, 0, c), packets, bad, total);
  rel(&e, 0, c); fclose(o); return 0;
}
