#include <errno.h>
#include <stdarg.h>
#include <stdio.h>
int *__errno(void) { return __errno_location(); }
int __android_log_print(int p, const char *t, const char *f, ...) { va_list v; va_start(v, f); int r = vfprintf(stderr, f, v); va_end(v); fputc('\n', stderr); return r; }
