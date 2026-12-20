/*
 * hide_android.so: an LD_PRELOAD shim for running tModLoader under PRoot on Android.
 *
 * MonoMod (used by tModLoader) decides the operating system is Android when both "/data" and
 * "/system/build.prop" exist, and then throws NotImplementedException because it has no
 * Android support for CoreCLR. Under PRoot on an Android phone those paths can be visible
 * inside the Linux guest, so this shim makes exactly these paths look missing (ENOENT):
 *
 *     /data   /system/build.prop
 *
 * Only those exact absolute paths are hidden (a trailing slash, "//" and "/./" are normalised
 * first); anything below /data, every other path and every relative path is passed through
 * untouched. The hidden list can be replaced at run time with HIDE_ANDROID_PATHS
 * (colon-separated absolute paths), which the tests use.
 *
 * Intercepted: stat/lstat/fstatat (+64), the glibc < 2.33 __xstat/__lxstat/__fxstatat (+64)
 * entry points older binaries such as the .NET 8 host link against, statx, access, faccessat,
 * euidaccess/eaccess, open/openat (+64 and the _FORTIFY_SOURCE __open_2 variants), fopen,
 * opendir, readlink/readlinkat and realpath/canonicalize_file_name.
 *
 * With HIDE_ANDROID_DEBUG=1 a constructor prints one line to stderr when the shim is loaded into a
 * process ("[hide_android] active in pid N: hiding /data /system/build.prop"), so a console shows
 * that the preload really happened. If ld.so cannot preload it, glibc prints
 * "ERROR: ld.so: object … cannot be preloaded" instead, and the app flags that line.
 *
 * Build (CI, Ubuntu runner): aarch64-linux-gnu-gcc -shared -fPIC -O2 -Wall -o hide_android.so
 *                            hide_android.c -ldl
 */
#define _GNU_SOURCE
/*
 * Debian/Ubuntu armhf toolchains predefine _FILE_OFFSET_BITS=64 and _TIME_BITS=64 (the "t64"
 * transition). That makes glibc's headers redirect open -> open64, stat -> __stat64_time64 and so
 * on, so defining both names in this file would emit the same symbol twice. Build against the
 * plain names and define the time64 entry points explicitly further down instead.
 */
#undef _FILE_OFFSET_BITS
#undef _TIME_BITS
#include <dirent.h>
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <unistd.h>

#define MAX_HIDDEN 16
#define MAX_PATH_LEN 4096

static const char *default_hidden[] = { "/data", "/system/build.prop" };
static char *hidden[MAX_HIDDEN];
static int hidden_count = -1;

static void load_hidden(void) {
    if (hidden_count >= 0) return;
    int count = 0;
    const char *env = getenv("HIDE_ANDROID_PATHS");
    if (env && *env) {
        char *copy = strdup(env);
        if (copy) {
            char *save = NULL;
            for (char *tok = strtok_r(copy, ":", &save); tok && count < MAX_HIDDEN; tok = strtok_r(NULL, ":", &save)) {
                if (tok[0] == '/') hidden[count++] = tok;
            }
        }
    }
    if (count == 0) {
        for (size_t i = 0; i < sizeof(default_hidden) / sizeof(default_hidden[0]); i++) {
            hidden[count++] = (char *)default_hidden[i];
        }
    }
    hidden_count = count;
}

/* Copies an absolute path without duplicate slashes, "/./" segments or a trailing slash. */
static int normalise(const char *path, char *out, size_t size) {
    size_t n = 0;
    const char *p = path;
    while (*p) {
        if (*p == '/') {
            while (*p == '/') p++;
            if (p[0] == '.' && (p[1] == '/' || p[1] == '\0')) { p++; continue; }
            if (*p == '\0') break;
            if (n + 1 >= size) return 0;
            out[n++] = '/';
        } else {
            if (n + 1 >= size) return 0;
            out[n++] = *p++;
        }
    }
    if (n == 0) { if (size < 2) return 0; out[n++] = '/'; }
    out[n] = '\0';
    return 1;
}

__attribute__((constructor)) static void announce(void) {
    const char *debug = getenv("HIDE_ANDROID_DEBUG");
    if (!debug || strcmp(debug, "1") != 0) return;
    load_hidden();
    char line[1024];
    int n = snprintf(line, sizeof line, "[hide_android] active in pid %d: hiding", (int)getpid());
    for (int i = 0; i < hidden_count && n > 0 && (size_t)n < sizeof line; i++) {
        n += snprintf(line + n, sizeof line - (size_t)n, " %s", hidden[i]);
    }
    if (n > 0 && (size_t)n < sizeof line - 1) { line[n++] = '\n'; }
    else { n = (int)strlen(line); }
    ssize_t ignored = write(2, line, (size_t)n);
    (void)ignored;
}

static int is_hidden(const char *path) {
    if (!path || path[0] != '/') return 0;
    load_hidden();
    char norm[MAX_PATH_LEN];
    if (!normalise(path, norm, sizeof norm)) return 0;
    for (int i = 0; i < hidden_count; i++) {
        if (strcmp(norm, hidden[i]) == 0) return 1;
    }
    return 0;
}

static int is_hidden_at(int dirfd, const char *path) {
    (void)dirfd; /* Only absolute paths are hidden; dirfd does not matter for them. */
    return is_hidden(path);
}

/* Looks up the next definition of `name` (normally glibc's) once; `fn_t` is its pointer type. */
#define REAL(name, fn_t)                                                \
    static fn_t real_##name;                                            \
    if (!real_##name) real_##name = (fn_t)dlsym(RTLD_NEXT, #name)

typedef int (*stat_fn)(const char *, struct stat *);
typedef int (*stat64_fn)(const char *, struct stat64 *);
typedef int (*fstatat_fn)(int, const char *, struct stat *, int);
typedef int (*fstatat64_fn)(int, const char *, struct stat64 *, int);
typedef int (*statx_fn)(int, const char *, int, unsigned int, struct statx *);
typedef int (*access_fn)(const char *, int);
typedef int (*faccessat_fn)(int, const char *, int, int);
typedef int (*open_fn)(const char *, int, ...);
typedef int (*openat_fn)(int, const char *, int, ...);
typedef FILE *(*fopen_fn)(const char *, const char *);
typedef DIR *(*opendir_fn)(const char *);
typedef ssize_t (*readlink_fn)(const char *, char *, size_t);
typedef ssize_t (*readlinkat_fn)(int, const char *, char *, size_t);

#define HIDE_OR(cond)                                                   \
    do { if (cond) { errno = ENOENT; return -1; } } while (0)

/* ---- stat family (glibc >= 2.33 exports these as real functions) ---- */
int stat(const char *path, struct stat *buf) {
    HIDE_OR(is_hidden(path));
    REAL(stat, stat_fn);
    if (real_stat) return real_stat(path, buf);
    return fstatat(AT_FDCWD, path, buf, 0);
}

int lstat(const char *path, struct stat *buf) {
    HIDE_OR(is_hidden(path));
    REAL(lstat, stat_fn);
    if (real_lstat) return real_lstat(path, buf);
    return fstatat(AT_FDCWD, path, buf, AT_SYMLINK_NOFOLLOW);
}

int fstatat(int dirfd, const char *path, struct stat *buf, int flags) {
    HIDE_OR(is_hidden_at(dirfd, path));
    REAL(fstatat, fstatat_fn);
    if (!real_fstatat) { errno = ENOSYS; return -1; }
    return real_fstatat(dirfd, path, buf, flags);
}

int stat64(const char *path, struct stat64 *buf) {
    HIDE_OR(is_hidden(path));
    REAL(stat64, stat64_fn);
    if (real_stat64) return real_stat64(path, buf);
    return fstatat64(AT_FDCWD, path, buf, 0);
}

int lstat64(const char *path, struct stat64 *buf) {
    HIDE_OR(is_hidden(path));
    REAL(lstat64, stat64_fn);
    if (real_lstat64) return real_lstat64(path, buf);
    return fstatat64(AT_FDCWD, path, buf, AT_SYMLINK_NOFOLLOW);
}

int fstatat64(int dirfd, const char *path, struct stat64 *buf, int flags) {
    HIDE_OR(is_hidden_at(dirfd, path));
    REAL(fstatat64, fstatat64_fn);
    if (!real_fstatat64) { errno = ENOSYS; return -1; }
    return real_fstatat64(dirfd, path, buf, flags);
}

/*
 * ---- glibc < 2.33 entry points ----
 * Binaries built against an older glibc (the .NET 8 host and runtime are) call these. Keep 32-bit
 * and 64-bit stat layouts separate so armhf (where struct stat != struct stat64) matches glibc.
 */
int __xstat(int ver, const char *path, struct stat *buf) {
    (void)ver;
    HIDE_OR(is_hidden(path));
    return fstatat(AT_FDCWD, path, buf, 0);
}

int __xstat64(int ver, const char *path, struct stat64 *buf) {
    (void)ver;
    HIDE_OR(is_hidden(path));
    return fstatat64(AT_FDCWD, path, buf, 0);
}

int __lxstat(int ver, const char *path, struct stat *buf) {
    (void)ver;
    HIDE_OR(is_hidden(path));
    return fstatat(AT_FDCWD, path, buf, AT_SYMLINK_NOFOLLOW);
}

int __lxstat64(int ver, const char *path, struct stat64 *buf) {
    (void)ver;
    HIDE_OR(is_hidden(path));
    return fstatat64(AT_FDCWD, path, buf, AT_SYMLINK_NOFOLLOW);
}

int __fxstatat(int ver, int dirfd, const char *path, struct stat *buf, int flags) {
    (void)ver;
    HIDE_OR(is_hidden_at(dirfd, path));
    return fstatat(dirfd, path, buf, flags);
}

int __fxstatat64(int ver, int dirfd, const char *path, struct stat64 *buf, int flags) {
    (void)ver;
    HIDE_OR(is_hidden_at(dirfd, path));
    return fstatat64(dirfd, path, buf, flags);
}

#if defined(__arm__) && !defined(__aarch64__)
/*
 * ---- glibc >= 2.34 time64 entry points (32-bit ARM only) ----
 * Binaries built with _TIME_BITS=64 (every Debian 13 / Ubuntu 24.04 armhf package) call these
 * instead of stat/lstat/fstatat. The buffer is a struct __stat64_t64 we never touch, so it is
 * passed through as an opaque pointer.
 */
typedef int (*stat_t64_fn)(const char *, void *);
typedef int (*fstatat_t64_fn)(int, const char *, void *, int);

int __fstatat64_time64(int dirfd, const char *path, void *buf, int flags) {
    HIDE_OR(is_hidden_at(dirfd, path));
    REAL(__fstatat64_time64, fstatat_t64_fn);
    if (!real___fstatat64_time64) { errno = ENOSYS; return -1; }
    return real___fstatat64_time64(dirfd, path, buf, flags);
}

int __stat64_time64(const char *path, void *buf) {
    HIDE_OR(is_hidden(path));
    REAL(__stat64_time64, stat_t64_fn);
    if (real___stat64_time64) return real___stat64_time64(path, buf);
    return __fstatat64_time64(AT_FDCWD, path, buf, 0);
}

int __lstat64_time64(const char *path, void *buf) {
    HIDE_OR(is_hidden(path));
    REAL(__lstat64_time64, stat_t64_fn);
    if (real___lstat64_time64) return real___lstat64_time64(path, buf);
    return __fstatat64_time64(AT_FDCWD, path, buf, AT_SYMLINK_NOFOLLOW);
}
#endif

int statx(int dirfd, const char *path, int flags, unsigned int mask, struct statx *buf) {
    HIDE_OR(is_hidden_at(dirfd, path));
    REAL(statx, statx_fn);
    if (!real_statx) { errno = ENOSYS; return -1; }
    return real_statx(dirfd, path, flags, mask, buf);
}

/* ---- access ---- */
int access(const char *path, int mode) {
    HIDE_OR(is_hidden(path));
    REAL(access, access_fn);
    if (!real_access) { errno = ENOSYS; return -1; }
    return real_access(path, mode);
}

int faccessat(int dirfd, const char *path, int mode, int flags) {
    HIDE_OR(is_hidden_at(dirfd, path));
    REAL(faccessat, faccessat_fn);
    if (!real_faccessat) { errno = ENOSYS; return -1; }
    return real_faccessat(dirfd, path, mode, flags);
}

int euidaccess(const char *path, int mode) {
    HIDE_OR(is_hidden(path));
    REAL(euidaccess, access_fn);
    if (!real_euidaccess) { errno = ENOSYS; return -1; }
    return real_euidaccess(path, mode);
}

int eaccess(const char *path, int mode) {
    return euidaccess(path, mode);
}

/* ---- open ---- */
static mode_t take_mode(int flags, va_list ap) {
    if (flags & (O_CREAT | O_TMPFILE)) return (mode_t)va_arg(ap, int);
    return 0;
}

/* Hidden paths cannot be opened or created: an O_CREAT on one also fails with ENOENT. */
int open(const char *path, int flags, ...) {
    va_list ap; va_start(ap, flags); mode_t mode = take_mode(flags, ap); va_end(ap);
    HIDE_OR(is_hidden(path));
    REAL(open, open_fn);
    if (!real_open) { errno = ENOSYS; return -1; }
    return real_open(path, flags, mode);
}

int open64(const char *path, int flags, ...) {
    va_list ap; va_start(ap, flags); mode_t mode = take_mode(flags, ap); va_end(ap);
    HIDE_OR(is_hidden(path));
    REAL(open64, open_fn);
    if (real_open64) return real_open64(path, flags, mode);
    return open(path, flags, mode);
}

int openat(int dirfd, const char *path, int flags, ...) {
    va_list ap; va_start(ap, flags); mode_t mode = take_mode(flags, ap); va_end(ap);
    HIDE_OR(is_hidden_at(dirfd, path));
    REAL(openat, openat_fn);
    if (!real_openat) { errno = ENOSYS; return -1; }
    return real_openat(dirfd, path, flags, mode);
}

int openat64(int dirfd, const char *path, int flags, ...) {
    va_list ap; va_start(ap, flags); mode_t mode = take_mode(flags, ap); va_end(ap);
    HIDE_OR(is_hidden_at(dirfd, path));
    REAL(openat64, openat_fn);
    if (real_openat64) return real_openat64(dirfd, path, flags, mode);
    return openat(dirfd, path, flags, mode);
}

int __open_2(const char *path, int flags) {
    HIDE_OR(is_hidden(path));
    return open(path, flags);
}

int __open64_2(const char *path, int flags) {
    HIDE_OR(is_hidden(path));
    return open64(path, flags);
}

int __openat_2(int dirfd, const char *path, int flags) {
    HIDE_OR(is_hidden_at(dirfd, path));
    return openat(dirfd, path, flags);
}

int __openat64_2(int dirfd, const char *path, int flags) {
    HIDE_OR(is_hidden_at(dirfd, path));
    return openat64(dirfd, path, flags);
}

FILE *fopen(const char *path, const char *mode) {
    if (is_hidden(path)) { errno = ENOENT; return NULL; }
    REAL(fopen, fopen_fn);
    if (!real_fopen) { errno = ENOSYS; return NULL; }
    return real_fopen(path, mode);
}

FILE *fopen64(const char *path, const char *mode) {
    if (is_hidden(path)) { errno = ENOENT; return NULL; }
    REAL(fopen64, fopen_fn);
    if (real_fopen64) return real_fopen64(path, mode);
    return fopen(path, mode);
}

/* ---- directories and links ---- */
DIR *opendir(const char *path) {
    if (is_hidden(path)) { errno = ENOENT; return NULL; }
    REAL(opendir, opendir_fn);
    if (!real_opendir) { errno = ENOSYS; return NULL; }
    return real_opendir(path);
}

ssize_t readlink(const char *path, char *buf, size_t size) {
    HIDE_OR(is_hidden(path));
    REAL(readlink, readlink_fn);
    if (!real_readlink) { errno = ENOSYS; return -1; }
    return real_readlink(path, buf, size);
}

ssize_t readlinkat(int dirfd, const char *path, char *buf, size_t size) {
    HIDE_OR(is_hidden_at(dirfd, path));
    REAL(readlinkat, readlinkat_fn);
    if (!real_readlinkat) { errno = ENOSYS; return -1; }
    return real_readlinkat(dirfd, path, buf, size);
}

typedef char *(*realpath_fn)(const char *, char *);
typedef char *(*canonicalize_fn)(const char *);

char *realpath(const char *path, char *resolved) {
    if (is_hidden(path)) { errno = ENOENT; return NULL; }
    REAL(realpath, realpath_fn);
    if (!real_realpath) { errno = ENOSYS; return NULL; }
    return real_realpath(path, resolved);
}

char *canonicalize_file_name(const char *path) {
    if (is_hidden(path)) { errno = ENOENT; return NULL; }
    REAL(canonicalize_file_name, canonicalize_fn);
    if (!real_canonicalize_file_name) { errno = ENOSYS; return NULL; }
    return real_canonicalize_file_name(path);
}
