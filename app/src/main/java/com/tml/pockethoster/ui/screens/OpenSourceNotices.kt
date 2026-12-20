package com.tml.pockethoster.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.tml.pockethoster.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Where a listed component comes from, which decides the obligations that apply. */
enum class NoticeGroup(val title: String) {
    APP("This app"),
    BUNDLED("Included in the app"),
    DOWNLOADED("Downloaded only when you install it (not included in the app)"),
}

/** A component, its license and where its source is. [licenseAsset] is null when no copy ships. */
data class OpenSourceNotice(
    val name: String,
    val license: String,
    val usage: String,
    val source: String,
    val licenseAsset: String?,
    val group: NoticeGroup,
)

/**
 * Every third-party component the app ships or installs. Keep in sync with app/build.gradle.kts,
 * workshop-bridge/PocketHoster.Workshop.csproj (and SteamKit2's own dependencies),
 * native/proot/build-proot.sh, native/proot/SOURCES.md and THIRD_PARTY_NOTICES.md.
 */
object OpenSourceNotices {
    val ALL = listOf(
        OpenSourceNotice(
            name = "tML Pocket Hoster",
            license = "GPL-3.0",
            usage = "This app, including hide_android.so, the Workshop bridge and the Rust UI renderer, is free software under the GNU General Public License v3, the same license as tML Pocket Launcher.",
            source = "https://github.com/ItzOliverGuys/tML-Pocket-Hoster",
            licenseAsset = "licenses/GPL-3.0.txt",
            group = NoticeGroup.APP,
        ),
        OpenSourceNotice(
            name = "PRoot 5.1.107.105 (termux/proot)",
            license = "GPL-2.0-or-later",
            usage = "Shipped as libproot.so and libproot-loader.so (arm64-v8a and armeabi-v7a), built from source; runs Linux tools inside the installed distribution.",
            source = "https://github.com/termux/proot/tree/313522956f1b189a231ae26e06b345c323eb8f44",
            licenseAsset = "licenses/proot-COPYING.txt",
            group = NoticeGroup.BUNDLED,
        ),
        OpenSourceNotice(
            name = "libtalloc 2.5.0 (Samba)",
            license = "LGPL-3.0-or-later",
            usage = "Statically linked into libproot.so. The combined libproot.so is distributed under GPL-3.0-or-later terms.",
            source = "https://www.samba.org/ftp/talloc/talloc-2.5.0.tar.gz",
            licenseAsset = "licenses/talloc-LGPL-3.0.txt",
            group = NoticeGroup.BUNDLED,
        ),
        OpenSourceNotice(
            name = "AndroidX and Jetpack Compose (Google)",
            license = "Apache-2.0",
            usage = "androidx.core, androidx.activity, Compose UI, Material 3 and Material Icons: the app's user interface.",
            source = "https://android.googlesource.com/platform/frameworks/support",
            licenseAsset = "licenses/Apache-2.0.txt",
            group = NoticeGroup.BUNDLED,
        ),
        OpenSourceNotice(
            name = "Kotlin standard library and kotlinx.coroutines (JetBrains)",
            license = "Apache-2.0",
            usage = "Runtime libraries of the Kotlin language the app is written in.",
            source = "https://github.com/JetBrains/kotlin",
            licenseAsset = "licenses/Apache-2.0.txt",
            group = NoticeGroup.BUNDLED,
        ),
        OpenSourceNotice(
            name = "Apache Commons Compress 1.28.0",
            license = "Apache-2.0",
            usage = "Unpacks tar.gz and zip downloads in Installations.",
            source = "https://github.com/apache/commons-compress",
            licenseAsset = "licenses/Apache-2.0.txt",
            group = NoticeGroup.BUNDLED,
        ),
        OpenSourceNotice(
            name = "SteamKit2 3.5.0 (SteamRE)",
            license = "LGPL-2.1",
            usage = "Unmodified library (SteamKit2.dll) used by the Workshop bridge to browse and download Steam Workshop items with an anonymous session. It is a separate file in assets/workshop/workshop.zip and can be replaced.",
            source = "https://github.com/SteamRE/SteamKit",
            licenseAsset = "licenses/SteamKit2-LGPL-2.1.txt",
            group = NoticeGroup.BUNDLED,
        ),
        OpenSourceNotice(
            name = "protobuf-net 3.4.30 (Marc Gravell)",
            license = "Apache-2.0",
            usage = "Dependency of SteamKit2, in the Workshop bridge.",
            source = "https://github.com/protobuf-net/protobuf-net",
            licenseAsset = "licenses/protobuf-net-Apache-2.0.txt",
            group = NoticeGroup.BUNDLED,
        ),
        OpenSourceNotice(
            name = "ZstdSharp.Port 0.8.8 (Oleg Stepanischev)",
            license = "MIT",
            usage = "Dependency of SteamKit2, in the Workshop bridge.",
            source = "https://github.com/oleg-st/ZstdSharp",
            licenseAsset = "licenses/ZstdSharp-MIT.txt",
            group = NoticeGroup.BUNDLED,
        ),
        OpenSourceNotice(
            name = "System.IO.Hashing 10.0.12 (.NET Foundation)",
            license = "MIT",
            usage = "Checksums in the Workshop bridge.",
            source = "https://github.com/dotnet/runtime",
            licenseAsset = "licenses/dotnet-runtime-MIT.txt",
            group = NoticeGroup.BUNDLED,
        ),
        OpenSourceNotice(
            name = "Debian 13 (trixie) root filesystem",
            license = "Debian Free Software Guidelines (per-package licenses)",
            usage = "Downloaded from the official debuerreotype images on first launch. Packages installed with apt keep their own licenses in /usr/share/doc inside the Linux environment.",
            source = "https://github.com/debuerreotype/docker-debian-artifacts",
            licenseAsset = null,
            group = NoticeGroup.DOWNLOADED,
        ),
        OpenSourceNotice(
            name = "Mono (Debian package mono-runtime)",
            license = "MIT (runtime) and others, per Debian package",
            usage = "Installed with apt from Debian when you create a Terraria server.",
            source = "https://packages.debian.org/trixie/mono-runtime",
            licenseAsset = null,
            group = NoticeGroup.DOWNLOADED,
        ),
        OpenSourceNotice(
            name = ".NET 8 Runtime (Microsoft)",
            license = "MIT",
            usage = "Downloaded from Microsoft's official release servers when you create a tModLoader server.",
            source = "https://github.com/dotnet/runtime",
            licenseAsset = "licenses/dotnet-runtime-MIT.txt",
            group = NoticeGroup.DOWNLOADED,
        ),
        OpenSourceNotice(
            name = "tModLoader",
            license = "MIT",
            usage = "Downloaded from the official tModLoader GitHub releases when you install it. tModLoader is made by the tModLoader team.",
            source = "https://github.com/tModLoader/tModLoader",
            licenseAsset = null,
            group = NoticeGroup.DOWNLOADED,
        ),
        OpenSourceNotice(
            name = "Terraria Dedicated Server (Re-Logic)",
            license = "Proprietary, © Re-Logic",
            usage = "Free official server files, downloaded directly from terraria.org on your device when you install them. Nothing from Terraria is included in the app.",
            source = "https://terraria.org",
            licenseAsset = null,
            group = NoticeGroup.DOWNLOADED,
        ),
        OpenSourceNotice(
            name = "frp (fatedier/frp)",
            license = "Apache-2.0",
            usage = "frpc is downloaded from the official GitHub releases when you turn on Public IP hosting.",
            source = "https://github.com/fatedier/frp",
            licenseAsset = "licenses/Apache-2.0.txt",
            group = NoticeGroup.DOWNLOADED,
        ),
    )

    const val WRITTEN_OFFER =
        "Source code: the exact sources and build script for libproot.so and libproot-loader.so are the pinned commits above and " +
            "native/proot/build-proot.sh in this app's repository. For at least three years from when you received this build, the " +
            "developer will provide the complete corresponding source code of the app and of libproot.so on request, for no more " +
            "than the cost of distribution."

    const val DISCLAIMER =
        "tML Pocket Hoster is an unofficial, fan-made app. It is not affiliated with, endorsed or sponsored by Re-Logic, the " +
            "tModLoader team, or Valve. Terraria is a trademark of Re-Logic. tModLoader is a trademark of its respective owners. " +
            "Steam and the Steam Workshop are trademarks of Valve Corporation. All other trademarks belong to their owners."
}

@Composable
internal fun OpenSourceNoticesDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current.applicationContext
    var open by remember { mutableStateOf<OpenSourceNotice?>(null) }
    val text by produceState<String?>(null, open) {
        val notice = open
        value = if (notice == null) null else withContext(Dispatchers.IO) {
            runCatching { context.assets.open(notice.licenseAsset!!).bufferedReader().use { it.readText() } }.getOrNull()
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(open?.name ?: stringResource(R.string.oss_title)) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val notice = open
                if (notice != null) {
                    Text(text ?: stringResource(R.string.readiness_loading), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                } else {
                    Text(OpenSourceNotices.DISCLAIMER, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                    NoticeGroup.entries.forEach { group ->
                        Text(group.title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 6.dp))
                        OpenSourceNotices.ALL.filter { it.group == group }.forEach { n ->
                            Column(modifier = Modifier.padding(bottom = 4.dp)) {
                                Text(n.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                Text("${n.license} · ${n.usage}", style = MaterialTheme.typography.bodySmall)
                                Text(n.source, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                                if (n.licenseAsset != null) {
                                    TextButton(onClick = { open = n }) { Text(stringResource(R.string.oss_view_license)) }
                                }
                            }
                        }
                    }
                    Text(OpenSourceNotices.WRITTEN_OFFER, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { if (open != null) open = null else onDismiss() }) {
                Text(stringResource(if (open != null) R.string.back else R.string.oss_close))
            }
        },
    )
}
