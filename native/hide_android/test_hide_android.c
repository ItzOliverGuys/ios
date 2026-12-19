/*
 * Checks hide_android.so: run once without LD_PRELOAD (expects the hidden paths to exist, so it
 * proves the fixture is real) and once with it (expects them missing, every other path intact).
 *   test_hide_android visible <dir> <file>    both must exist
 *   test_hide_android hidden  <dir> <file> <child-of-dir>
 * With LD_PRELOAD set, HIDE_ANDROID_PATHS=<dir>:<file> (or the defaults /data and
 * /system/build.prop) must make <dir> and <file> look missing while <child-of-dir> and "/" stay.
 */
#define _GNU_SOURCE
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

static int failures = 0;

static void expect(int cond, const char *what, const char *path) {
    if (!cond) { failures++; printf("FAIL %s %s (errno %d %s)\n", what, path, errno, strerror(errno)); }
    else printf("ok   %s %s\n", what, path);
}

static int exists_all_ways(const char *p, int is_dir) {
    struct stat st; struct statx sx; int fd; int ok = 1;
    errno = 0; ok &= stat(p, &st) == 0;
    errno = 0; ok &= lstat(p, &st) == 0;
    errno = 0; ok &= fstatat(AT_FDCWD, p, &st, 0) == 0;
    errno = 0; ok &= statx(AT_FDCWD, p, 0, STATX_BASIC_STATS, &sx) == 0;
    errno = 0; ok &= access(p, F_OK) == 0;
    errno = 0; ok &= faccessat(AT_FDCWD, p, F_OK, 0) == 0;
    errno = 0; fd = open(p, O_RDONLY); ok &= fd >= 0; if (fd >= 0) close(fd);
    errno = 0; fd = openat(AT_FDCWD, p, O_RDONLY); ok &= fd >= 0; if (fd >= 0) close(fd);
    { char *r = realpath(p, NULL); ok &= r != NULL; free(r); }
    if (is_dir) { DIR *d = opendir(p); ok &= d != NULL; if (d) closedir(d); }
    else { FILE *f = fopen(p, "r"); ok &= f != NULL; if (f) fclose(f); }
    return ok;
}

static int missing_all_ways(const char *p, int is_dir) {
    struct stat st; struct statx sx; int ok = 1;
    errno = 0; ok &= stat(p, &st) == -1 && errno == ENOENT;
    errno = 0; ok &= lstat(p, &st) == -1 && errno == ENOENT;
    errno = 0; ok &= fstatat(AT_FDCWD, p, &st, 0) == -1 && errno == ENOENT;
    errno = 0; ok &= statx(AT_FDCWD, p, 0, STATX_BASIC_STATS, &sx) == -1 && errno == ENOENT;
    errno = 0; ok &= access(p, F_OK) == -1 && errno == ENOENT;
    errno = 0; ok &= faccessat(AT_FDCWD, p, F_OK, 0) == -1 && errno == ENOENT;
    errno = 0; ok &= open(p, O_RDONLY) == -1 && errno == ENOENT;
    errno = 0; ok &= openat(AT_FDCWD, p, O_RDONLY) == -1 && errno == ENOENT;
    char buf[64]; errno = 0; ok &= readlink(p, buf, sizeof buf) == -1 && errno == ENOENT;
    errno = 0; ok &= realpath(p, NULL) == NULL && errno == ENOENT;
    if (is_dir) { errno = 0; ok &= opendir(p) == NULL && errno == ENOENT; }
    else { errno = 0; ok &= fopen(p, "r") == NULL && errno == ENOENT; }
    return ok;
}

int main(int argc, char **argv) {
    if (argc < 4) { fprintf(stderr, "usage\n"); return 2; }
    const char *dir = argv[2], *file = argv[3];
    if (strcmp(argv[1], "visible") == 0) {
        expect(exists_all_ways(dir, 1), "visible", dir);
        expect(exists_all_ways(file, 0), "visible", file);
    } else {
        char slashed[512], doubled[512];
        snprintf(slashed, sizeof slashed, "%s/", dir);
        snprintf(doubled, sizeof doubled, "/%s", dir);
        expect(missing_all_ways(dir, 1), "hidden", dir);
        expect(missing_all_ways(slashed, 1), "hidden", slashed);
        expect(missing_all_ways(doubled, 1), "hidden", doubled);
        expect(missing_all_ways(file, 0), "hidden", file);
        if (argc > 4) expect(exists_all_ways(argv[4], 0), "still visible", argv[4]);
        expect(exists_all_ways("/", 1), "still visible", "/");
        expect(exists_all_ways("/etc/hostname", 0) || access("/etc/hostname", F_OK) != 0, "passthrough", "/etc/hostname");
    }
    printf("%s\n", failures ? "RESULT: FAILED" : "RESULT: PASSED");
    return failures ? 1 : 0;
}
