#!/usr/bin/env bash
# Builds PRoot (termux/proot) and its loader from pinned sources for Android arm64-v8a or
# armeabi-v7a and writes them as libproot.so and libproot-loader.so, the names Android extracts
# from an APK's lib/<abi>/ into the app's nativeLibraryDir, the one app folder it may execute
# from.
#
# Nothing here is downloaded as a prebuilt binary: libtalloc and PRoot are compiled from source
# with the Android NDK. Pinned inputs (see SOURCES.md):
#   PRoot     https://github.com/termux/proot  tag v5.1.107.105, commit 313522956f1b189a231ae26e06b345c323eb8f44 (GPL-2.0-or-later)
#   libtalloc https://www.samba.org/ftp/talloc/talloc-2.5.0.tar.gz  sha256 912afa23...  (LGPL-3.0-or-later), linked statically
#
# Usage:
#   ANDROID_NDK_HOME=/path/to/ndk native/proot/build-proot.sh [output-dir] [arm64-v8a|armeabi-v7a]
# Output dir defaults to app/src/main/jniLibs/<abi> (git-ignored; CI builds it in its own job).
#
# For a host test build (no NDK) set PROOT_TOOLCHAIN=host and CC, AR, STRIP to a compiler for
# Linux aarch64 or armhf; the result is NOT an Android binary and must never be packaged.
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(cd "$HERE/../.." && pwd)"
TARGET_ABI="${2:-${PROOT_ABI:-arm64-v8a}}"
OUT="${1:-$REPO/app/src/main/jniLibs/$TARGET_ABI}"
WORK="${PROOT_WORK_DIR:-$REPO/build/proot-native-$TARGET_ABI}"

case "$TARGET_ABI" in
    arm64-v8a)
        NDK_TARGET="aarch64-linux-android"
        VERIFY_MACHINE="aarch64"
        VERIFY_ALIGN=16384
        # Android 15+ 64-bit devices may use 16 KB pages; every ELF we ship there must load.
        PAGE_FLAGS="-Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384"
        NEEDS_LOADER_INFO=1
        ;;
    armeabi-v7a)
        NDK_TARGET="armv7a-linux-androideabi"
        VERIFY_MACHINE="arm"
        VERIFY_ALIGN=4096
        PAGE_FLAGS="-Wl,-z,max-page-size=4096 -Wl,-z,common-page-size=4096"
        NEEDS_LOADER_INFO=0
        ;;
    *)
        echo "Unsupported ABI '$TARGET_ABI' (expected arm64-v8a or armeabi-v7a)" >&2
        exit 1
        ;;
esac

PROOT_REPO="https://github.com/termux/proot.git"
PROOT_COMMIT="313522956f1b189a231ae26e06b345c323eb8f44"
PROOT_VERSION="5.1.107.105"
TALLOC_VERSION="2.5.0"
TALLOC_URL="https://www.samba.org/ftp/talloc/talloc-${TALLOC_VERSION}.tar.gz"
TALLOC_SHA256="912afa237510ae542a7733998eb18a12bcda35ab6729c8e2ddb43e8d0ebab007"
ANDROID_API=26

log() { printf '\n== %s (%s)\n' "$*" "$TARGET_ABI"; }

TOOLCHAIN="${PROOT_TOOLCHAIN:-ndk}"
if [ "$TOOLCHAIN" = "ndk" ]; then
    NDK="${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-}}"
    [ -n "$NDK" ] && [ -d "$NDK" ] || { echo "Set ANDROID_NDK_HOME to an Android NDK (r28 or newer)" >&2; exit 1; }
    HOST_TAG="$(uname -s | tr 'A-Z' 'a-z')-x86_64"
    TC="$NDK/toolchains/llvm/prebuilt/$HOST_TAG/bin"
    [ -d "$TC" ] || { echo "NDK toolchain not found at $TC" >&2; exit 1; }
    export CC="$TC/${NDK_TARGET}${ANDROID_API}-clang"
    export AR="$TC/llvm-ar"
    export STRIP="$TC/llvm-strip"
    export OBJCOPY="$TC/llvm-objcopy"
    export OBJDUMP="$TC/llvm-objdump"
    NDK_REVISION="$(sed -n 's/^Pkg.Revision *= *//p' "$NDK/source.properties" 2>/dev/null || echo unknown)"
else
    : "${CC:?CC must be set for PROOT_TOOLCHAIN=host}" "${AR:?}" "${STRIP:?}"
    NDK_REVISION="none (host test build)"
fi

rm -rf "$WORK"
mkdir -p "$WORK" "$OUT"

log "libtalloc $TALLOC_VERSION"
curl -fsSL --retry 3 -o "$WORK/talloc.tar.gz" "$TALLOC_URL"
echo "$TALLOC_SHA256  $WORK/talloc.tar.gz" | sha256sum -c -
tar -xzf "$WORK/talloc.tar.gz" -C "$WORK"
TALLOC_SRC="$WORK/talloc-$TALLOC_VERSION"
# Same cross answers as termux-packages/packages/libtalloc/build.sh.
cp "$HERE/talloc-cross-answers.txt" "$TALLOC_SRC/cross-answers.txt"
(
    cd "$TALLOC_SRC"
    PYTHONHASHSEED=1 ./configure --disable-rpath --disable-python --cross-compile --cross-answers=cross-answers.txt >"$WORK/talloc-configure.log" 2>&1 \
        || { tail -40 "$WORK/talloc-configure.log"; exit 1; }
    # libtalloc.so is talloc.c plus libreplace (replace.c supplies functions the C library may
    # lack, e.g. memset_explicit on older Android API levels). Compile both with the flags waf
    # uses and archive them, without linking waf's shared library.
    cd bin/default
    TALLOC_CFLAGS=(-O2 -fPIC -D_GNU_SOURCE=1 -D_XOPEN_SOURCE_EXTENDED=1 -D__STDC_WANT_LIB_EXT1__=1 -fvisibility=hidden
        '-DSTATIC_talloc_MODULES=NULL' '-DSTATIC_talloc_MODULES_PROTO=extern void __talloc_dummy_module_proto(void)'
        -I. -I../.. -Ilib/replace -I../../lib/replace)
    "$CC" "${TALLOC_CFLAGS[@]}" -c ../../talloc.c -o talloc.o
    "$CC" "${TALLOC_CFLAGS[@]}" -c ../../lib/replace/replace.c -o replace.o
    rm -f libtalloc.a
    "$AR" rcs libtalloc.a talloc.o replace.o
)
TALLOC_INC="$TALLOC_SRC"
TALLOC_LIB="$WORK/talloc-lib"
mkdir -p "$TALLOC_LIB"
cp "$TALLOC_SRC/bin/default/libtalloc.a" "$TALLOC_LIB/"   # only the .a, so -ltalloc links statically

log "PRoot $PROOT_VERSION ($PROOT_COMMIT)"
PROOT_SRC="$WORK/proot"
git init -q "$PROOT_SRC"
git -C "$PROOT_SRC" fetch -q --depth 1 "$PROOT_REPO" "$PROOT_COMMIT"
git -C "$PROOT_SRC" checkout -q FETCH_HEAD
[ "$(git -C "$PROOT_SRC" rev-parse HEAD)" = "$PROOT_COMMIT" ] || { echo "PRoot commit mismatch" >&2; exit 1; }

# Flags: termux-packages/packages/proot/build.sh uses -DARG_MAX=131072 and a fixed VERSION.
# The loader is not bundled into proot (PROOT_UNBUNDLE_LOADER); the app always passes its path
# in PROOT_LOADER, so the compiled-in fallback path is deliberately one that does not exist.
# HAS_LOADER_32BIT is cleared: each ABI APK ships its own matching loader binary.
export CPPFLAGS="-DARG_MAX=131072 -DVERSION=\\\"${PROOT_VERSION}-tmlph\\\" -I$TALLOC_INC"
# extension/ashmem_memfd/ashmem_memfd.c calls strcmp/memset without <string.h>. NDK clang makes
# implicit declarations an error; clang knows both library builtins' real signatures, so the
# error is downgraded to a warning (force-including <string.h> breaks loader.c, which defines
# its own static basename()). No source file is patched.
export CFLAGS="-O2 -fPIE -Wno-error=implicit-function-declaration"
export LDFLAGS="-pie -L$TALLOC_LIB $PAGE_FLAGS"
export LOADER_LDFLAGS="$PAGE_FLAGS"
if [ "$TOOLCHAIN" = "host" ]; then
    # Host test build (glibc, dynamically linked): for testing only, never packaged.
    export CFLAGS="-O2"
    export LDFLAGS="-L$TALLOC_LIB $PAGE_FLAGS"
fi
MAKE_ARGS=(-C "$PROOT_SRC/src" GIT=false "CC=$CC" "STRIP=$STRIP" "OBJCOPY=${OBJCOPY:-objcopy}" "OBJDUMP=${OBJDUMP:-objdump}"
    PROOT_UNBUNDLE_LOADER=/nonexistent/tml-pocket-hoster-proot-loader HAS_LOADER_32BIT= V=1)
make "${MAKE_ARGS[@]}" loader/loader
if [ "$NEEDS_LOADER_INFO" = "1" ]; then
    # loader-info.c normally comes from `readelf | gawk`; generate it the same way in Python so the
    # build needs neither GNU readelf nor gawk. Its timestamp is newer than loader/loader, so make
    # keeps it.
    python3 "$HERE/gen_loader_info.py" "$PROOT_SRC/src/loader/loader" > "$PROOT_SRC/src/loader/loader-info.c"
fi
make "${MAKE_ARGS[@]}" -j"$(nproc 2>/dev/null || echo 2)" proot

log "Packaging"
cp "$PROOT_SRC/src/proot" "$OUT/libproot.so"
cp "$PROOT_SRC/src/loader/loader" "$OUT/libproot-loader.so"
"$STRIP" "$OUT/libproot.so" "$OUT/libproot-loader.so"
chmod 755 "$OUT/libproot.so" "$OUT/libproot-loader.so"

python3 "$HERE/verify_elf.py" --machine "$VERIFY_MACHINE" --min-align "$VERIFY_ALIGN" "$OUT/libproot.so" "$OUT/libproot-loader.so"

cat > "$WORK/proot-build-info.txt" <<EOF
abi ${TARGET_ABI}
proot ${PROOT_VERSION} commit ${PROOT_COMMIT} (${PROOT_REPO})
libtalloc ${TALLOC_VERSION} sha256 ${TALLOC_SHA256} (${TALLOC_URL})
toolchain ${TOOLCHAIN} ndk ${NDK_REVISION} api ${ANDROID_API}
libproot.so sha256 $(sha256sum "$OUT/libproot.so" | cut -d' ' -f1)
libproot-loader.so sha256 $(sha256sum "$OUT/libproot-loader.so" | cut -d' ' -f1)
EOF
cat "$WORK/proot-build-info.txt"
