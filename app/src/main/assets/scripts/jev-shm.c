/* Lets Chromium run under proot. Chromium reopens its shared memory read-only through
   /proc/self/fd and aborts unless the kernel agrees that the new descriptor is read-only.
   proot answers that reopen with a duplicate of the read-write one. So regions are backed by
   an unlinked temporary file whose read-only descriptor is opened before the unlink. */
#define _GNU_SOURCE
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <stdarg.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <unistd.h>

static __thread int spare = -1; /* read-only twin of this thread's newest region */

static int create_region(void) {
  char path[] = "/tmp/.jev-shm-XXXXXX";
  int fd = mkostemp(path, O_CLOEXEC);
  if (fd < 0) return -1;
  if (spare >= 0) close(spare);
  spare = (int)syscall(SYS_openat, AT_FDCWD, path, O_RDONLY | O_CLOEXEC, 0);
  unlink(path);
  return fd;
}

long syscall(long number, ...) {
  static long (*real)(long, ...);
  if (!real) real = (long (*)(long, ...))dlsym(RTLD_NEXT, "syscall");
  long a[6];
  va_list args;
  va_start(args, number);
  for (int i = 0; i < 6; i++) a[i] = va_arg(args, long);
  va_end(args);
  if (number == SYS_memfd_create && a[0] && !strcmp((const char *)a[0], "shared-memory-region"))
    return create_region();
  return real(number, a[0], a[1], a[2], a[3], a[4], a[5]);
}

static int take_spare(const char *path, int flags) {
  struct stat want, have;
  if (spare < 0 || (flags & O_ACCMODE) != O_RDONLY || strncmp(path, "/proc/self/fd/", 14)) return -1;
  if (fstat(atoi(path + 14), &want) || fstat(spare, &have)) return -1;
  if (want.st_ino != have.st_ino || want.st_dev != have.st_dev) return -1;
  int fd = spare;
  spare = -1;
  return fd;
}

#define WRAP_OPEN(name) \
  int name(const char *path, int flags, ...) { \
    static int (*real)(const char *, int, ...); \
    if (!real) real = (int (*)(const char *, int, ...))dlsym(RTLD_NEXT, #name); \
    va_list args; \
    va_start(args, flags); \
    int mode = va_arg(args, int); \
    va_end(args); \
    int fd = take_spare(path, flags); \
    return fd >= 0 ? fd : real(path, flags, mode); \
  }
WRAP_OPEN(open)
WRAP_OPEN(open64)

/* Regular files cannot be sealed; the regions work without it. */
#define WRAP_FCNTL(name) \
  int name(int fd, int cmd, ...) { \
    static int (*real)(int, int, ...); \
    if (!real) real = (int (*)(int, int, ...))dlsym(RTLD_NEXT, #name); \
    va_list args; \
    va_start(args, cmd); \
    long arg = va_arg(args, long); \
    va_end(args); \
    int result = real(fd, cmd, arg); \
    return result < 0 && cmd == F_ADD_SEALS && errno == EINVAL ? 0 : result; \
  }
WRAP_FCNTL(fcntl)
WRAP_FCNTL(fcntl64)
