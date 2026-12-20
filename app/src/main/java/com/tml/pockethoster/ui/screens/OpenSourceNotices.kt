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

/** A third-party component shipped in the APK, its license and where its source is. */
data class OpenSourceNotice(
    val name: String,
    val license: String,
    val usage: String,
    val source: String,
    val licenseAsset: String,
)

object OpenSourceNotices {
    /** Must match native/proot/build-proot.sh and native/proot/SOURCES.md. */
    val ALL = listOf(
        OpenSourceNotice(
            name = "PRoot 5.1.107.105 (termux/proot)",
            license = "GPL-2.0-or-later",
            usage = "Shipped as libproot.so and libproot-loader.so (arm64-v8a and armeabi-v7a), built from source; runs Linux tools inside the installed distributions.",
            source = "https://github.com/termux/proot/tree/313522956f1b189a231ae26e06b345c323eb8f44",
            licenseAsset = "licenses/proot-COPYING.txt",
        ),
        OpenSourceNotice(
            name = "libtalloc 2.5.0 (Samba)",
            license = "LGPL-3.0-or-later",
            usage = "Statically linked into libproot.so.",
            source = "https://www.samba.org/ftp/talloc/talloc-2.5.0.tar.gz",
            licenseAsset = "licenses/talloc-LGPL-3.0.txt",
        ),
        OpenSourceNotice(
            name = "GNU General Public License v3",
            license = "GPL-3.0",
            usage = "Referenced by the LGPL-3.0 (libtalloc). PRoot is GPL-2.0-or-later, so the combined libproot.so is distributed under GPL-3.0-or-later terms.",
            source = "https://www.gnu.org/licenses/gpl-3.0.txt",
            licenseAsset = "licenses/GPL-3.0.txt",
        ),
    )

    const val WRITTEN_OFFER =
        "Source code: the exact sources and build script for libproot.so and libproot-loader.so are the pinned commits above and " +
            "native/proot/build-proot.sh in this app's repository. For at least three years from when you received this build, the " +
            "developer will provide the complete corresponding source code on request, for no more than the cost of distribution."
}

@Composable
internal fun OpenSourceNoticesDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current.applicationContext
    var open by remember { mutableStateOf<OpenSourceNotice?>(null) }
    val text by produceState<String?>(null, open) {
        val notice = open
        value = if (notice == null) null else withContext(Dispatchers.IO) {
            runCatching { context.assets.open(notice.licenseAsset).bufferedReader().use { it.readText() } }.getOrNull()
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
                    OpenSourceNotices.ALL.forEach { n ->
                        Column(modifier = Modifier.padding(bottom = 4.dp)) {
                            Text(n.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text("${n.license} · ${n.usage}", style = MaterialTheme.typography.bodySmall)
                            Text(n.source, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                            TextButton(onClick = { open = n }) { Text(stringResource(R.string.oss_view_license)) }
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
