/* remux_harness <lib> <in> <out> [speed] */
#include <dlfcn.h>
#include <jni.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
static jlong st[4];
static const char *JNICALL chars(JNIEnv *e, jstring s, jboolean *c) { return (const char *) s; }
static void JNICALL freechars(JNIEnv *e, jstring s, const char *c) {}
static void JNICALL get(JNIEnv *e, jlongArray a, jsize i, jsize n, jlong *v) { memcpy(v, st + i, n * sizeof *v); }
static void JNICALL set(JNIEnv *e, jlongArray a, jsize i, jsize n, const jlong *v) { memcpy(st + i, v, n * sizeof *v); }
static struct JNINativeInterface_ fn;
int main(int n, char **a) {
  void *h = dlopen(a[1], RTLD_NOW); if (!h) { puts(dlerror()); return 1; }
  fn.GetStringUTFChars = chars; fn.ReleaseStringUTFChars = freechars; fn.GetLongArrayRegion = get; fn.SetLongArrayRegion = set;
  JNIEnv e = &fn;
  jint (*run)(JNIEnv *, jclass, jstring, jstring, jlongArray, jlong) = dlsym(h, "Java_fr_moniptv_Remux_run"); if (!run) { puts("no symbol"); return 1; }
  int r = run(&e, 0, (jstring) a[2], (jstring) a[3], 0, n > 4 ? atoll(a[4]) : 0);
  printf("ret %d, %lld ms, %lld video, %lld audio\n", r, (long long) st[0], (long long) st[2], (long long) st[3]); return r != 0;
}
