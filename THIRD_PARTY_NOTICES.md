# Third-party notices

tML Pocket Hoster is licensed under the GNU General Public License v3.0 (see `LICENSE`), the same license as [tML Pocket Launcher](https://github.com/FireworkSky/tML-Pocket-Launcher). The app shows this list in Profile → Open source licenses and third-party notices (`app/src/main/java/com/tml/pockethoster/ui/screens/OpenSourceNotices.kt`); keep both in sync.

## Disclaimer

tML Pocket Hoster is an unofficial, fan-made app. It is not affiliated with, endorsed or sponsored by Re-Logic, the tModLoader team, or Valve. Terraria is a trademark of Re-Logic. tModLoader is a trademark of its respective owners. Steam and the Steam Workshop are trademarks of Valve Corporation.

## Included in the APK

| Component | Version | License | Use | Source | License text |
|---|---|---|---|---|---|
| PRoot (termux/proot) | 5.1.107.105, commit 3135229 | GPL-2.0-or-later | `libproot.so`, `libproot-loader.so`, built from source in CI | https://github.com/termux/proot | `app/src/main/assets/licenses/proot-COPYING.txt` |
| libtalloc (Samba) | 2.5.0 | LGPL-3.0-or-later | Statically linked into `libproot.so` (combined work under GPL-3.0-or-later) | https://www.samba.org/ftp/talloc/ | `talloc-LGPL-3.0.txt`, `GPL-3.0.txt` |
| AndroidX / Jetpack Compose (core, activity, ui, material3, material-icons-extended) | BOM 2025.12.01 | Apache-2.0 | UI | https://android.googlesource.com/platform/frameworks/support | `Apache-2.0.txt` |
| Kotlin stdlib, kotlinx.coroutines | (transitive) | Apache-2.0 | Language runtime | https://github.com/JetBrains/kotlin | `Apache-2.0.txt` |
| Apache Commons Compress | 1.28.0 | Apache-2.0 | Archive extraction | https://github.com/apache/commons-compress | `Apache-2.0.txt` |
| SteamKit2 | 3.5.0 | LGPL-2.1 | Unmodified `SteamKit2.dll` in `assets/workshop/workshop.zip` (Workshop bridge, anonymous session) | https://github.com/SteamRE/SteamKit | `SteamKit2-LGPL-2.1.txt` |
| protobuf-net | 3.4.30 | Apache-2.0 | SteamKit2 dependency | https://github.com/protobuf-net/protobuf-net | `protobuf-net-Apache-2.0.txt` |
| ZstdSharp.Port | 0.8.8 | MIT | SteamKit2 dependency | https://github.com/oleg-st/ZstdSharp | `ZstdSharp-MIT.txt` |
| System.IO.Hashing | 10.0.12 | MIT | Workshop bridge | https://github.com/dotnet/runtime | `dotnet-runtime-MIT.txt` |

Own code under GPL-3.0: the Android app, `native/hide_android`, `native/hoster-ui-rs` (no third-party crates), `native/runtime-check`, `workshop-bridge`.

Test-only dependencies (not in the APK): JUnit 4.13.2 (EPL-1.0), org.json (Public Domain / JSON License), AndroidX Test (Apache-2.0).

## Included in the iOS app (branch `ios`, sideloaded IPA)

| Component | Version | License | Use | Source |
|---|---|---|---|---|
| .NET Mono runtime pack (libmonosgen-2.0, base class library, System.*.Native) | 10.0.16 | MIT | Embedded runtime that runs the server in interpreter mode; CoreLib AOT-compiled at build time | https://github.com/dotnet/runtime (nuget.org runtime packs) |
| System.Security.Permissions, System.Windows.Extensions | 10.0.16 | MIT | Needed by Terraria's embedded Newtonsoft.Json | https://github.com/dotnet/runtime |
| Mono.Cecil | 0.11.6 | MIT | The bootstrap patches the app's own copy of the downloaded TerrariaServer.exe so it can run inside an app | https://github.com/jbevain/cecil |
| Compose Multiplatform, Kotlin/Native | (see Gradle files) | Apache-2.0 | UI and app code | https://github.com/JetBrains/compose-multiplatform |

Own code under GPL-3.0: `iosApp/Bootstrap` (PocketHost.Bootstrap), `iosApp/Compat/System.Windows.Forms` (an inert stand-in with the original's assembly identity; no Microsoft code). Nothing from Terraria is in the IPA.

## Downloaded on the device at the user's request (not in the APK or this repository)

| Component | License | From |
|---|---|---|
| Debian 13 root filesystem and apt packages (ICU, Mono, …) | Per package (DFSG) | debuerreotype/docker-debian-artifacts, deb.debian.org |
| .NET 8 Runtime | MIT | Microsoft release servers |
| tModLoader | MIT | github.com/tModLoader/tModLoader releases |
| Terraria Dedicated Server | Proprietary, © Re-Logic | terraria.org (only the managed files, fetched by range request; on iOS the app patches its own local copy to run in-process) |
| frp client (frpc) | Apache-2.0 | github.com/fatedier/frp releases |
| Steam Workshop items | Their authors' terms | Steam, anonymous download |

## Source code offer

The complete corresponding source of the app, `libproot.so` and `libproot-loader.so` (including `native/proot/build-proot.sh` and the pinned upstream sources) is available from the developer on request for at least three years after a build is distributed, for no more than the cost of distribution.
