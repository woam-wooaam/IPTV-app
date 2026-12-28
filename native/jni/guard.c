/* Writes a short report when native code crashes: signal, address and the libraries involved.
   Android 11 gives an app no other way to learn it. Only async-signal-safe calls in the handler. */
#include <fcntl.h>
#include <jni.h>
#include <signal.h>
#include <stdint.h>
#include <string.h>
#include <sys/prctl.h>
#include <ucontext.h>
#include <unistd.h>

static const int SIGNALS[] = {SIGSEGV, SIGBUS, SIGABRT, SIGILL, SIGFPE};
static struct sigaction before[5];
static char path[512], maps[65536];
static volatile sig_atomic_t busy;

static void put(int fd, const char *s) { ssize_t r = write(fd, s, strlen(s)); (void) r; }

static void hex(int fd, uintptr_t v) {
  char b[20];
  int i = 19;
  b[i] = 0;
  do { b[--i] = "0123456789abcdef"[v & 15]; v >>= 4; } while (v);
  put(fd, "0x");
  put(fd, b + i);
}

static uintptr_t number(const char **p) {
  uintptr_t v = 0;
  for (;; (*p)++) {
    char c = **p;
    if (c >= '0' && c <= '9') v = v << 4 | (uintptr_t) (c - '0'); else if (c >= 'a' && c <= 'f') v = v << 4 | (uintptr_t) (c - 'a' + 10); else return v;
  }
}

/* "libffmpeg.so+0x1234": found by reading the list of mapped files piece by piece. */
static void place(int out, uintptr_t pc) {
  int fd = open("/proc/self/maps", O_RDONLY | O_CLOEXEC);
  size_t have = 0;
  ssize_t n;
  if (fd >= 0) {
    while ((n = read(fd, maps + have, sizeof maps - 1 - have)) > 0) {
      have += (size_t) n;
      maps[have] = 0;
      char *line = maps, *end;
      while ((end = strchr(line, '\n'))) {
        *end = 0;
        const char *p = line;
        uintptr_t a = number(&p), b = 0, off;
        if (*p == '-') { p++; b = number(&p); }
        if (pc >= a && pc < b) {
          p += 6; /* " r-xp " */
          off = number(&p);
          const char *name = strrchr(line, '/');
          put(out, name ? name + 1 : "?");
          put(out, "+");
          hex(out, pc - a + off);
          put(out, "\n");
          close(fd);
          return;
        }
        line = end + 1;
      }
      have = strlen(line);
      memmove(maps, line, have);
      if (have >= sizeof maps - 1) have = 0;
    }
    close(fd);
  }
  hex(out, pc);
  put(out, "\n");
}

static void crashed(int sig, siginfo_t *info, void *context) {
  int which = 0;
  for (int i = 0; i < 5; i++) if (SIGNALS[i] == sig) which = i;
  if (!busy) {
    busy = 1;
    int fd = open(path, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0600);
    if (fd >= 0) {
      ucontext_t *u = (ucontext_t *) context;
      uintptr_t pc = 0;
      char s[4] = {(char) ('0' + sig / 10), (char) ('0' + sig % 10), 0, 0};
      put(fd, "Signal ");
      put(fd, s);
      put(fd, ", adresse ");
      hex(fd, (uintptr_t) info->si_addr);
      char thread[17] = {0};
      prctl(PR_GET_NAME, thread, 0, 0, 0);
      put(fd, ", fil ");
      put(fd, thread);
      put(fd, "\n");
#if defined(__aarch64__)
      pc = u->uc_mcontext.pc;
      uintptr_t fp = u->uc_mcontext.regs[29], sp = u->uc_mcontext.sp;
      place(fd, pc);
      place(fd, u->uc_mcontext.regs[30]);
      for (int i = 0; i < 14 && fp >= sp && fp < sp + (8 << 20) && !(fp & 7); i++) {
        uintptr_t *f = (uintptr_t *) fp;
        if (f[1] < 4096) break;
        place(fd, f[1]);
        if (f[0] <= fp) break;
        fp = f[0];
      }
#elif defined(__arm__)
      pc = u->uc_mcontext.arm_pc;
      place(fd, pc);
      place(fd, u->uc_mcontext.arm_lr);
#elif defined(__x86_64__)
      pc = (uintptr_t) u->uc_mcontext.gregs[REG_RIP];
      place(fd, pc);
#elif defined(__i386__)
      pc = (uintptr_t) u->uc_mcontext.gregs[REG_EIP];
      place(fd, pc);
#endif
      close(fd);
    }
  }
  /* Android's own report comes next: with its handler back in place, the same instruction fails again. */
  sigaction(sig, &before[which], NULL);
  if (sig == SIGABRT || info->si_code <= 0) raise(sig);
}

JNIEXPORT void JNICALL Java_fr_moniptv_NativeGuard_install(JNIEnv *env, jclass c, jstring file) {
  const char *f = (*env)->GetStringUTFChars(env, file, NULL);
  if (!f) return;
  strncpy(path, f, sizeof path - 1);
  (*env)->ReleaseStringUTFChars(env, file, f);
  struct sigaction a;
  memset(&a, 0, sizeof a);
  a.sa_sigaction = crashed;
  a.sa_flags = SA_SIGINFO | SA_ONSTACK;
  for (int i = 0; i < 5; i++) sigaction(SIGNALS[i], &a, &before[i]);
}
