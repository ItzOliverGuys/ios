# hide_android.so

LD_PRELOAD shim that lets tModLoader run under PRoot on an Android phone.

MonoMod (used by tModLoader) reports the OS as **Android** when `/data` and
`/system/build.prop` both exist (`MonoMod.Utils.PlatformDetection`), and then
`MonoMod.Core.DetourFactory` throws `NotImplementedException`. The shim makes exactly those two
paths look missing (`ENOENT`) for `stat`/`lstat`/`fstatat`(64), the pre-2.33
`__xstat`/`__lxstat`/`__fxstatat`(64) entry points, `statx`, `access`/`faccessat`/`euidaccess`,
`open`/`openat`(64, and `__open_2` variants), `fopen`, `opendir` and `readlink`(`at`). Every
other path, including anything *below* `/data`, is passed through.

`HIDE_ANDROID_PATHS=/a:/b` replaces the hidden list (used by tests).

## Build (CI job "hide_android")

```
aarch64-linux-gnu-gcc -shared -fPIC -O2 -Wall -Wextra -o hide_android.so hide_android.c -ldl
```

Linux aarch64, glibc. The APK ships it as `assets/linux/hide_android.so`; the app copies it to
`filesDir/linux/tools/hide_android/` and binds it into the guest at
`/opt/tml-pocket-hoster/shim/hide_android.so`.

## Tests

- `test_hide_android.c`: every intercepted call reports the hidden paths missing and other
  paths present (CI runs it on x86_64 with a native build of the same source).
- `monomod-check/`: prints `MonoMod.Utils.PlatformDetection.OS` (MonoMod.Utils 25.0.8) with and
  without the shim; CI expects `Android` without it and `Linux` with it.
