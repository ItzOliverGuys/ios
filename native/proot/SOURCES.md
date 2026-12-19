# PRoot sources and licences

The app ships two executables in `lib/arm64-v8a/` of the APK:

| File | What it is |
|------|------------|
| `libproot.so` | PRoot, the user-space `chroot`/`mount --bind` emulator (ptrace based) |
| `libproot-loader.so` | PRoot's ELF loader, unbundled (`PROOT_UNBUNDLE_LOADER`) so it can be executed from `nativeLibraryDir` |

They are **not committed** to this repository. CI (job `proot` in
`.github/workflows/android-build.yml`) builds them from source with
`native/proot/build-proot.sh` and copies them into `app/src/main/jniLibs/arm64-v8a/`
before Gradle packages the APK. A build without them reports "PRoot not in this build".

No prebuilt binary is downloaded. Every input is pinned:

## PRoot

- Upstream: https://github.com/termux/proot
- Version: v5.1.107.105
- Commit: `313522956f1b189a231ae26e06b345c323eb8f44`
- Licence: GNU General Public License, version 2 or (at your option) any later version
  (GPL-2.0-or-later). Copyright STMicroelectronics and the PRoot / Termux contributors.
  Licence and copyright notice: `native/proot/licenses/proot-COPYING.txt`
  (also shipped as `assets/licenses/proot-COPYING.txt`, shown in Settings → Open-source notices).
- Changes applied by the build script: compiled with `-DPROOT_UNBUNDLE_LOADER` pointing at the
  app's `libproot-loader.so`, version suffix `-tmlph`, and `-Wno-error=implicit-function-declaration` (upstream
  `extension/ashmem_memfd/ashmem_memfd.c` calls `strcmp`/`memset` without `<string.h>`, which
  NDK clang otherwise rejects; clang resolves both as library builtins). No source file is patched.

## libtalloc (linked statically into `libproot.so`)

- Upstream: https://www.samba.org/ftp/talloc/talloc-2.5.0.tar.gz
- Version: 2.5.0
- SHA-256 of the tarball: `912afa237510ae542a7733998eb18a12bcda35ab6729c8e2ddb43e8d0ebab007`
  (checked by `build-proot.sh` before it is unpacked)
- Licence: GNU Lesser General Public License, version 3 or later (LGPL-3.0-or-later).
  Texts: `native/proot/licenses/talloc-LGPL-3.0.txt` and `native/proot/licenses/GPL-3.0.txt`.
- Cross-compile answers for its waf configure step: `native/proot/talloc-cross-answers.txt`.
- Because talloc is linked statically, the object files needed to relink `libproot.so` against a
  modified talloc are reproducible from this repository with `build-proot.sh`.

## Toolchain

- Android NDK r28 (version pinned in the workflow, `NDK_VERSION`), clang target
  `aarch64-linux-android26` (minSdk 26).
- Linked with `-Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384` so both files load on
  devices with 16 KB pages. CI checks ELF class, machine (AArch64) and LOAD alignment with
  `native/proot/verify_elf.py`.
- Each CI build writes `proot-build-info.txt` (inputs, toolchain and SHA-256 of both outputs),
  uploaded with the binaries in the `proot-arm64-v8a` artifact.

## Reproducing the build

```sh
export ANDROID_NDK_HOME=/path/to/android-ndk-r28
native/proot/build-proot.sh /tmp/proot-out/arm64-v8a
```

## Written offer for source code

The PRoot and libtalloc binaries in this app are distributed under the GPL-2.0-or-later and
LGPL-3.0-or-later. The complete corresponding source code is the pinned upstream source listed
above plus this repository's `native/proot/` directory (build script and configure answers),
which together reproduce the binaries exactly as shipped.

For at least three years after the last distribution of any APK containing these binaries, the
maintainer of tML Pocket Hoster (GitHub: ItzOliverGuys) will provide, to any third party who asks,
a complete machine-readable copy of that corresponding source code, for no more than the cost of
physically performing the distribution. Ask by opening an issue at
https://github.com/ItzOliverGuys/tML-Pocket-Hoster/issues.
