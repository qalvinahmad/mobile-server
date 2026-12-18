/*
 * Preloaded into containers. Without root there is no network namespace and no port below 1024,
 * so bind() is where "port 80 of the container" becomes a port of the phone.
 *
 *   MS_PORT=80:8090   the port the program asks for, and the one it gets
 *   MS_LOCAL=1        listen on loopback when the program asks for all interfaces
 *
 * It links against nothing, so one file serves both musl and glibc images. Statically linked
 * programs ignore it. Rebuild with:
 *   gcc -Os -fPIC -shared -nostdlib -fno-stack-protector -fno-builtin -s \
 *       -Wl,--build-id=none -Wl,-z,max-page-size=16384 -o container-net.so container-net.c
 */
typedef unsigned char u8;
typedef unsigned short u16;

extern char *getenv(const char *);
extern int *__errno_location(void);

static long call(long n, long a, long b, long c, long d, long e) {
    register long x8 __asm__("x8") = n;
    register long x0 __asm__("x0") = a;
    register long x1 __asm__("x1") = b;
    register long x2 __asm__("x2") = c;
    register long x3 __asm__("x3") = d;
    register long x4 __asm__("x4") = e;
    __asm__ volatile("svc 0" : "+r"(x0) : "r"(x8), "r"(x1), "r"(x2), "r"(x3), "r"(x4) : "memory", "cc");
    return x0;
}

static int number(const char **s) {
    int n = 0;
    while (**s >= '0' && **s <= '9') n = n * 10 + (*(*s)++ - '0');
    return n;
}

static int zero(const u8 *p, int n) {
    while (n--) if (*p++) return 0;
    return 1;
}

__attribute__((visibility("default"))) int bind(int fd, const void *addr, unsigned len) {
    u8 copy[28];
    const u8 *in = addr;
    int family = len >= 16 && in ? *(const u16 *)in : 0;
    if ((family == 2 && len <= 28) || (family == 10 && len == 28)) {
        for (unsigned i = 0; i < len; i++) ((volatile u8 *)copy)[i] = in[i];
        const char *map = getenv("MS_PORT"), *local = getenv("MS_LOCAL");
        if (map) {
            int from = number(&map);
            if (*map++ == ':' && from == (copy[2] << 8 | copy[3])) {
                int to = number(&map);
                copy[2] = to >> 8;
                copy[3] = to;
            }
        }
        if (local && *local == '1') {
            if (family == 2 && zero(copy + 4, 4)) {
                copy[4] = 127;
                copy[7] = 1;
            } else if (family == 10 && zero(copy + 8, 16)) {
                int only = 0, size = sizeof only;
                call(209, fd, 41, 26, (long)&only, (long)&size); /* getsockopt IPV6_V6ONLY */
                if (!only) {
                    copy[18] = copy[19] = 255;
                    copy[20] = 127;
                }
                copy[23] = 1;
            }
        }
        addr = copy;
    }
    long r = call(200, fd, (long)addr, len, 0, 0);
    if (r < 0) {
        *__errno_location() = -r;
        return -1;
    }
    return 0;
}
