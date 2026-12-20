<div align="center">

<img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" width="96" alt="tML Pocket Hoster icon" />

# tML Pocket Hoster

**Host Terraria and tModLoader servers right from your Android phone.**

[![Discord](https://img.shields.io/badge/Discord-Join-5865F2?logo=discord&logoColor=white)](https://discord.gg/96U5MwkqQG)
[![QQ](https://img.shields.io/badge/QQ-Group-12B7F5?logo=tencentqq&logoColor=white)](https://qm.qq.com/q/260HNI4rsU)
[![Patreon](https://img.shields.io/badge/Patreon-Support-FF424D?logo=patreon&logoColor=white)](https://www.patreon.com/cw/tMLPocketLauncher)
[![Afdian](https://img.shields.io/badge/Afdian-Support-946CE6)](https://ifdian.net/a/FireworkSky)
[![License: GPL-3.0](https://img.shields.io/badge/License-GPL--3.0-blue.svg)](LICENSE)

</div>

---

## What it does

tML Pocket Hoster runs a real Linux environment on your phone (no root needed) and uses it to host dedicated servers your friends can join.

- 🌳 **tModLoader servers** with mod management and **Steam Workshop** browsing and downloads
- ⚔️ **Vanilla Terraria servers** using the official server files from terraria.org
- 🌍 **Public IP hosting** through an frp tunnel, so friends can join from anywhere
- 📁 **File manager** for each server: import, export, zip, rename, edit
- 🖥️ **Live console** with start, stop and restart
- 🧠 **RAM allocation** per server, with a live memory bar
- 🔋 **Background hosting** that keeps servers running with the screen off

## Supported devices

| | |
|---|---|
| **Android** | 8.0 (API 26) or newer |
| **CPU** | ARM64 (`arm64-v8a`) and ARM32 (`armeabi-v7a`) |
| **Root** | Not needed |

Download the APK that matches your phone. Most phones from the last few years are ARM64.

## Getting started

1. **Install the APK** and open the app.
2. **First launch** sets up the Linux environment (Debian 13) and the packages it needs. This is a one-time download.
3. **Tap Create (+)** and pick **Terraria** or **tModLoader**. When you tap Next, the app installs what that server needs: the server files plus Mono (Terraria) or .NET 8 (tModLoader).
4. **Finish the wizard**, add mods if you like, and press **Start**.
5. **Share the address** from the Home screen, or turn on Public IP hosting so friends outside your Wi-Fi can join.

Everything else (updates, extra versions, frpc) lives in **Profile → Installations**.

## Community

Questions, bug reports, or just want to show off your server?

- 💬 **Discord:** https://discord.gg/96U5MwkqQG
- 🐧 **QQ group:** https://qm.qq.com/q/260HNI4rsU

## Support us

If the app is useful to you, you can help keep it going:

- ❤️ **Patreon:** https://www.patreon.com/cw/tMLPocketLauncher
- ⚡ **Afdian (爱发电):** https://ifdian.net/a/FireworkSky

## Building from source

CI builds every push to `main` and every pull request (`.github/workflows/android-build.yml`) and uploads debug and release APKs for both ABIs as artifacts.

To build locally you need JDK 17 and the Android SDK (API 36). The native parts (PRoot, the Rust UI renderer, `hide_android.so`, the .NET helpers) are built by CI jobs; see the workflow for the exact steps.

```bash
./gradlew assembleDebug             # APK for all ABIs
./gradlew assembleDebug -PtargetAbi=armeabi-v7a   # one ABI only
./gradlew testDebugUnitTest         # unit tests
```

### Project layout

```
app/                    Android app (Kotlin, Jetpack Compose, Material 3)
native/proot/           PRoot + libtalloc build script and licenses
native/hide_android/    LD_PRELOAD shim that lets tModLoader run under PRoot
native/hoster-ui-rs/    Rust GLES3 background renderer
native/runtime-check/   Tiny .NET program that checks the runtime works
workshop-bridge/        .NET Steam Workshop helper (SteamKit2)
docs/                   Developer notes
```

More technical detail (storage layout, Installations, compatibility research, tests) is in [docs/DEVELOPER_NOTES.md](docs/DEVELOPER_NOTES.md).

## License

tML Pocket Hoster is free software under the **GNU General Public License v3.0**, the same license as [tML Pocket Launcher](https://github.com/FireworkSky/tML-Pocket-Launcher). See [LICENSE](LICENSE) and [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for the libraries it includes and the software it downloads.

## Disclaimer

tML Pocket Hoster is an unofficial, fan-made app. It is not affiliated with, endorsed or sponsored by Re-Logic, the tModLoader team, or Valve. Terraria is a trademark of Re-Logic. Steam and the Steam Workshop are trademarks of Valve Corporation. No game files are included in the app; the Terraria server is downloaded from terraria.org on your device.
