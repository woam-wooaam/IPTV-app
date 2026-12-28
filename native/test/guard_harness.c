/* guard_harness <lib> <report> <1: null write, 2: abort, 3: crash inside the library> */
#define _GNU_SOURCE
#include <dlfcn.h>
#include <signal.h>
#include <string.h>
#include <jni.h>
#include <stdio.h>
#include <stdlib.h>
/* The library speaks Android's sigaction structure (64-bit layout); this translates it for glibc. */
struct bionic { int flags; void *handler; unsigned long mask; void (*restorer)(void); };
int translated(int sig, const struct bionic *n, struct bionic *o) {
  struct sigaction a, b; memset(&a, 0, sizeof a);
  if (n) { a.sa_flags = n->flags; a.sa_sigaction = n->handler; }
  int r = ((int (*)(int, const struct sigaction *, struct sigaction *)) dlsym(RTLD_NEXT, "sigaction"))(sig, n ? &a : 0, o ? &b : 0);
  if (o) { o->flags = b.sa_flags; o->handler = b.sa_sigaction; o->mask = 0; }
  return r;
}
__asm__(".globl sigaction\n.set sigaction, translated\n");
static const char *JNICALL chars(JNIEnv *e, jstring s, jboolean *c) { return (const char *) s; }
static void JNICALL freechars(JNIEnv *e, jstring s, const char *c) {}
static struct JNINativeInterface_ fn;
__attribute__((noinline)) void deep(int n, volatile int *p) { if (n) deep(n - 1, p); else *p = 1; __asm__ volatile(""); }
int main(int n, char **a) {
  void *h = dlopen(a[1], RTLD_NOW); if (!h) { puts(dlerror()); return 1; }
  fn.GetStringUTFChars = chars; fn.ReleaseStringUTFChars = freechars; JNIEnv e = &fn;
  ((void (*)(JNIEnv *, jclass, jstring)) dlsym(h, "Java_fr_moniptv_NativeGuard_install"))(&e, 0, (jstring) a[2]);
  int k = atoi(a[3]); if (k == 1) deep(3, 0); if (k == 2) abort();
  ((jint (*)(JNIEnv *, jobject, jlong)) dlsym(h, "Java_com_google_android_exoplayer2_ext_ffmpeg_FfmpegDecoder_ffmpegGetChannelCount"))(&e, 0, 16);
  puts("still alive"); return 0;
}
