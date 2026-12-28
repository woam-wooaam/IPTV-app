/* compress_harness <lib> probe <in> | <lib> make <in> <out> <hevc> <w> <h> <packets.bin>: packets.bin holds csd size, csd, then (time us, key, size, bytes)... */
#include <dlfcn.h>
#include <jni.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
static jlong arr[16];
static jbyte *csd; static int32_t ncsd;
static const char *JNICALL chars(JNIEnv *e, jstring s, jboolean *c) { return (const char *) s; }
static void JNICALL freechars(JNIEnv *e, jstring s, const char *c) {}
static void JNICALL set(JNIEnv *e, jlongArray a, jsize i, jsize n, const jlong *v) { memcpy(arr + i, v, n * sizeof *v); }
static jsize JNICALL len(JNIEnv *e, jarray a) { return ncsd; }
static void JNICALL bytes(JNIEnv *e, jbyteArray a, jsize i, jsize n, jbyte *b) { memcpy(b, csd + i, n); }
static void *JNICALL direct(JNIEnv *e, jobject b) { return b; }
static struct JNINativeInterface_ fn;
int main(int n, char **a) {
  void *h = dlopen(a[1], RTLD_NOW); if (!h) { puts(dlerror()); return 1; }
  fn.GetStringUTFChars = chars; fn.ReleaseStringUTFChars = freechars; fn.SetLongArrayRegion = set; fn.GetArrayLength = len; fn.GetByteArrayRegion = bytes; fn.GetDirectBufferAddress = direct;
  JNIEnv e = &fn;
  if (!strcmp(a[2], "probe")) {
    jint (*probe)(JNIEnv *, jclass, jstring, jlongArray) = dlsym(h, "Java_fr_moniptv_Compressor_probe");
    printf("%d :", probe(&e, 0, (jstring) a[3], 0)); for (int i = 0; i < 12; i++) printf(" %lld", (long long) arr[i]); puts(""); return 0;
  }
  jint (*probe)(JNIEnv *, jclass, jstring, jlongArray) = dlsym(h, "Java_fr_moniptv_Compressor_probe");
  jlong (*open)(JNIEnv *, jclass, jstring, jstring, jboolean, jint, jint, jbyteArray, jlong, jlongArray) = dlsym(h, "Java_fr_moniptv_Compressor_open");
  jint (*write)(JNIEnv *, jclass, jlong, jobject, jint, jint, jlong, jboolean) = dlsym(h, "Java_fr_moniptv_Compressor_write");
  jint (*close)(JNIEnv *, jclass, jlong, jboolean, jlongArray) = dlsym(h, "Java_fr_moniptv_Compressor_close");
  if (probe(&e, 0, (jstring) a[3], 0)) { puts("probe"); return 1; }
  jlong base = arr[11];
  FILE *f = fopen(a[8], "rb"); fread(&ncsd, 4, 1, f); csd = malloc(ncsd + 1); fread(csd, 1, ncsd, f);
  jlong s = open(&e, 0, (jstring) a[3], (jstring) a[4], atoi(a[5]), atoi(a[6]), atoi(a[7]), 0, base, 0);
  if (!s) { printf("open %lld\n", (long long) arr[0]); return 1; }
  int64_t t; int32_t key, size; int r = 0; char *b = malloc(20000000);
  while (!r && fread(&t, 8, 1, f) == 1) { fread(&key, 4, 1, f); fread(&size, 4, 1, f); fread(b + 7, 1, size, f); r = write(&e, 0, s, (jobject) b, 7, size, t, key); }
  int c = close(&e, 0, s, n <= 9, 0);
  printf("write %d, close %d, %lld images, %lld sons\n", r, c, (long long) arr[0], (long long) arr[1]); return r || c;
}
