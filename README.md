<div align="center">

<h1>tML Pocket Hoster</h1>

<img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" width="80" height="80" alt="tML Pocket Hoster icon" />

**Host Terraria and tModLoader servers on your Android phone. No root, no PC, Steam Workshop mods built in.**

![Android 8+ · ARM64 · ARM32](https://img.shields.io/badge/Android-8%2B%20%7C%20ARM64%20%7C%20ARM32-278557?logo=android&logoColor=white)
![.NET 8 · Mono](https://img.shields.io/badge/.NET%208-Mono-512BD4?logo=dotnet&logoColor=white)
![Debian 13 via PRoot](https://img.shields.io/badge/Debian%2013-PRoot-A81D33?logo=debian&logoColor=white)
[![GPL-3.0](https://img.shields.io/badge/license-GPL--3.0-e56b24)](LICENSE)
<br />
[![Download Android APK](https://img.shields.io/badge/Download-APK-238636?logo=android&logoColor=white)](https://github.com/ItzOliverGuys/tML-Pocket-Hoster/actions/workflows/android-build.yml)
[![Discord members](https://img.shields.io/badge/dynamic/json?url=https%3A%2F%2Fdiscord.com%2Fapi%2Fv10%2Finvites%2F96U5MwkqQG%3Fwith_counts%3Dtrue&query=%24.approximate_member_count&label=Discord&suffix=%20members&logo=discord&logoColor=white&color=5865F2)](https://discord.gg/96U5MwkqQG)
[![QQ group](https://img.shields.io/badge/QQ-Group-12b7f5?logo=qq&logoColor=white)](https://qm.qq.com/q/260HNI4rsU)
[![Patreon](https://img.shields.io/badge/Patreon-Support-FF424D?logo=patreon&logoColor=white)](https://www.patreon.com/cw/tMLPocketLauncher)
[![Afdian](https://img.shields.io/badge/Afdian-Support-946CE6)](https://ifdian.net/a/FireworkSky)

A companion to [tML Pocket Launcher](https://github.com/FireworkSky/tML-Pocket-Launcher): play on one phone, host on another.

[Quick start](#quick-start) · [Docs](docs/DEVELOPER_NOTES.md) · [Community](#community-and-contact) · [Support us](#support-us) · [Build](#build)

<img src="docs/screenshots/home.jpg" width="300" alt="tML Pocket Hoster home screen" />

</div>

## Features

- **Servers** — Host vanilla Terraria or tModLoader dedicated servers, with a five-step Create wizard for world size, difficulty, seed, players and port.
- **Mods** — Browse and download Steam Workshop mods, enable them per server, and fetch missing dependencies.
- **Public IP** — Let friends join from anywhere through an frp tunnel. Without it, the app shows your Wi-Fi address for players on the same network.
- **Console** — Live server output with start, stop, restart and commands.
- **Files** — A file manager for every server: import, export, ZIP, rename, edit, and open server folders from the system file picker.
- **Performance** — Per-server RAM allocation with a live memory bar, and hosting that keeps running with the screen off.
- **One-tap setup** — The app installs Debian 13, Mono and .NET 8 for you. Nothing to configure by hand.

## Quick start

You need **Android 8 or later** on an **ARM64 or ARM32** phone, some free storage for the Linux environment and server files, and an internet connection for the first setup.

1. [Download the APK](https://github.com/ItzOliverGuys/tML-Pocket-Hoster/actions/workflows/android-build.yml) for your phone (`arm64-v8a` for most phones, `armeabi-v7a` for older ones) and install it.
2. On first launch, let the app set up its Linux environment. This is a one-time download.
3. Tap **Create (+)**, pick **Terraria** or **tModLoader**, and tap **Next**. The app installs the server files and the runtime it needs.
4. Finish the wizard, add mods in **Mods**, then press **Start** on Home.
5. Copy the address from the **Connection** card and send it to your friends.

<details>
<summary>Public IP, compatibility, and limits</summary>

- **Public IP** needs an frp relay. Turn it on in **Server settings → Network** and install **frp Tunnel Client** in **Profile → Installations**. Without frpc the server still starts and is reachable on your local network.
- **Terraria** servers run the official `TerrariaServer.exe` from terraria.org with Debian's Mono. Only the managed server files are downloaded, on your phone.
- **tModLoader** servers run on .NET 8 inside PRoot. Mod compatibility and performance depend on your device and how much RAM you give the server.
- **ARM32** phones are supported with a separate APK; large modpacks may need more memory than a 32-bit process can use.
- Android may stop background apps to save battery. Allow the app to run in the background for long sessions.

</details>

## Community and contact

[Discord](https://discord.gg/96U5MwkqQG) · [QQ group](https://qm.qq.com/q/260HNI4rsU) · [Issues](https://github.com/ItzOliverGuys/tML-Pocket-Hoster/issues)

When reporting an issue, include your device, Android version, app version, server type and version, steps to reproduce, and the console output.

## Support us

If the app is useful to you, you can help keep it going:

[Patreon](https://www.patreon.com/cw/tMLPocketLauncher) · [Afdian (爱发电)](https://ifdian.net/a/FireworkSky)

## Thanks

Thank you to the **tModLoader team** and everyone who contributes to the mod loader, its APIs and its documentation, and to **FireworkSky** and the [tML Pocket Launcher](https://github.com/FireworkSky/tML-Pocket-Launcher) contributors. Thanks also to the [Termux PRoot](https://github.com/termux/proot) and [SteamKit](https://github.com/SteamRE/SteamKit) projects. [tModLoader on GitHub](https://github.com/tModLoader/tModLoader)

## Build

<details>
<summary>Build instructions and repository layout</summary>

### Prerequisites

- JDK 17
- Android SDK Platform 36 and the Android NDK
- .NET SDK 8 (for the Workshop bridge and runtime check)
- Rust with the `aarch64-linux-android` and `armv7-linux-androideabi` targets (for the UI renderer)

The native parts (PRoot, `hide_android.so`, the Rust renderer and the .NET helpers) are built by the CI workflow, [`android-build.yml`](.github/workflows/android-build.yml). Follow its steps to build them locally, or download them from a CI run.

### Gradle

```bash
git clone https://github.com/ItzOliverGuys/tML-Pocket-Hoster.git
cd tML-Pocket-Hoster

./gradlew assembleDebug                              # universal debug APK
./gradlew assembleDebug -PtargetAbi=arm64-v8a        # one ABI only
./gradlew assembleDebug -PtargetAbi=armeabi-v7a
./gradlew testDebugUnitTest                          # unit tests
./gradlew connectedDebugAndroidTest                  # instrumented tests (device or emulator)
```

CI builds every push to `main` and every pull request, and uploads `tML-Pocket-Hoster-arm64-v8a` and `tML-Pocket-Hoster-armeabi-v7a` APKs as artifacts.

### Layout

| Directory | Responsibility |
| --- | --- |
| `app/` | Kotlin Jetpack Compose app, server host service, installer, file provider |
| `native/proot/` | PRoot and libtalloc build script, pinned sources and licenses |
| `native/hide_android/` | `LD_PRELOAD` shim that lets tModLoader run under PRoot |
| `native/hoster-ui-rs/` | Rust GLES3 background renderer |
| `native/runtime-check/` | Small .NET program that checks the runtime works |
| `workshop-bridge/` | .NET Steam Workshop helper built on SteamKit2 |
| `docs/` | Developer notes and screenshots |

</details>

## License

tML Pocket Hoster is licensed under the GNU General Public License v3.0, the same license as tML Pocket Launcher. [Full license](LICENSE)

Terraria, tModLoader and Steam marks belong to their respective owners. [Third-party notices](THIRD_PARTY_NOTICES.md)

<details>
<summary>Third-party components and licenses</summary>

### Included in the app

| Library | Copyright / attribution | License | Official link |
| --- | --- | --- | --- |
| PRoot 5.1.107.105 | PRoot and Termux contributors | GPL-2.0-or-later | [termux/proot](https://github.com/termux/proot) |
| libtalloc 2.5.0 | Samba Team | LGPL-3.0-or-later | [samba.org](https://www.samba.org/ftp/talloc/) |
| SteamKit2 3.5.0 | Ryan Stecker & SteamRE Team | LGPL-2.1 | [SteamRE/SteamKit](https://github.com/SteamRE/SteamKit) |
| protobuf-net 3.4.30 | Marc Gravell | Apache-2.0 | [protobuf-net](https://github.com/protobuf-net/protobuf-net) |
| ZstdSharp.Port 0.8.8 | Oleg Stepanischev | MIT | [oleg-st/ZstdSharp](https://github.com/oleg-st/ZstdSharp) |
| System.IO.Hashing 10.0.12 | .NET Foundation | MIT | [dotnet/runtime](https://github.com/dotnet/runtime) |
| Apache Commons Compress 1.28.0 | The Apache Software Foundation | Apache-2.0 | [Apache Commons](https://commons.apache.org/proper/commons-compress/) |
| Jetpack Compose & AndroidX | Google / Android Open Source Project | Apache-2.0 | [AndroidX](https://developer.android.com/jetpack/androidx) |
| Kotlin & kotlinx.coroutines | JetBrains | Apache-2.0 | [JetBrains/kotlin](https://github.com/JetBrains/kotlin) |

### Downloaded on your phone (not included in the app)

| Component | License | Source |
| --- | --- | --- |
| Debian 13 and apt packages (Mono, ICU…) | Per package | [Debian](https://www.debian.org/) |
| .NET 8 Runtime | MIT | [Microsoft](https://dotnet.microsoft.com/) |
| tModLoader | MIT | [tModLoader/tModLoader](https://github.com/tModLoader/tModLoader) |
| Terraria Dedicated Server | Proprietary, © Re-Logic | [terraria.org](https://terraria.org/) |
| frp client | Apache-2.0 | [fatedier/frp](https://github.com/fatedier/frp) |

</details>

## Disclaimer

tML Pocket Hoster is an unofficial, fan-made app. It is not affiliated with, endorsed or sponsored by Re-Logic, the tModLoader team, or Valve. Terraria is a trademark of Re-Logic. Steam and the Steam Workshop are trademarks of Valve Corporation.
