package com.tml.pockethoster.ui.screens

import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.tml.pockethoster.R
import com.tml.pockethoster.runtime.CoreClrRuntimeManager
import com.tml.pockethoster.runtime.CoreClrRuntimeStatus
import com.tml.pockethoster.runtime.CoreClrSource
import com.tml.pockethoster.runtime.InstalledTmlVersion
import com.tml.pockethoster.runtime.RemoteTmlRelease
import com.tml.pockethoster.runtime.TmlPackageManager
import com.tml.pockethoster.ui.components.GridBackground
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun CoreClrRuntimeScreen(
    runtimeStatus: CoreClrRuntimeStatus,
    installedTmlVersions: List<InstalledTmlVersion>,
    anyServerRunning: Boolean,
    coreClrManager: CoreClrRuntimeManager,
    packageManager: TmlPackageManager,
    onRefreshRuntime: () -> Unit,
    onOpenInstallations: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var remoteReleases by remember { mutableStateOf<List<RemoteTmlRelease>>(emptyList()) }
    var isFetchingReleases by remember { mutableStateOf(false) }
    var isInstalling by remember { mutableStateOf(false) }
    var installProgress by remember { mutableFloatStateOf(0f) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    val coreClrOptions = remember(runtimeStatus.abiInfo.activeRuntimeAbi) {
        coreClrManager.availableOptions(runtimeStatus.abiInfo.activeRuntimeAbi)
    }

    BackHandler { onBack() }

    val importNupkgLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val abi = runtimeStatus.abiInfo.activeRuntimeAbi
        val rid = if (abi == "armeabi-v7a") "android-arm" else "android-arm64"
        val defaultOption = coreClrOptions.first()
        scope.launch {
            isInstalling = true
            installProgress = 0.25f
            statusMessage = "Importing local CoreCLR .nupkg..."
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        coreClrManager.installFromNupkgStream(abi, rid, defaultOption.version, stream)
                    } ?: error("Unable to open package stream")
                }
            }
            isInstalling = false
            installProgress = 0f
            statusMessage = res.fold(
                onSuccess = {
                    onRefreshRuntime()
                    "Installed local CoreCLR .NET ${defaultOption.version} ($abi)"
                },
                onFailure = { err -> "CoreCLR import failed: ${err.message}" },
            )
        }
    }

    val importZipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            isInstalling = true
            installProgress = 0.25f
            statusMessage = "Importing local tModLoader.zip..."
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val fileName = context.contentResolver
                        .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
                        ?.removeSuffix(".zip")
                        ?: "imported-${System.currentTimeMillis()}"
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        packageManager.installTmlFromZipStream(fileName, stream)
                    } ?: error("Unable to open ZIP stream")
                }
            }
            isInstalling = false
            installProgress = 0f
            statusMessage = result.fold(
                onSuccess = { installed ->
                    onRefreshRuntime()
                    "Installed tModLoader ${installed.versionTag}"
                },
                onFailure = { err -> "Import failed: ${err.message}" },
            )
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        GridBackground(modifier = Modifier.matchParentSize())
        Column(
            modifier = Modifier
                .widthIn(max = 680.dp)
                .fillMaxSize(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.back),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.coreclr_runtime_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = stringResource(R.string.coreclr_runtime_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (statusMessage != null) {
                    item {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Text(
                                    text = statusMessage.orEmpty(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                )
                                if (isInstalling) {
                                    Spacer(modifier = Modifier.height(8.dp))
                                    LinearProgressIndicator(
                                        progress = { installProgress.coerceIn(0f, 1f) },
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }
                        }
                    }
                }

                item {
                    val abi = runtimeStatus.abiInfo
                    RuntimeSectionCard(title = "Android CoreCLR Runtime") {
                        RuntimeKeyValue("Active Runtime ABI", abi.activeRuntimeAbi)
                        RuntimeKeyValue("Device 64-bit Support", if (abi.is64BitDevice) "ARM64 (64-bit)" else "32-bit only")
                        RuntimeKeyValue(
                            "Runtime Source",
                            when (runtimeStatus.source) {
                                CoreClrSource.DOWNLOADED -> "Downloaded (.NET ${runtimeStatus.installedVersion})"
                                CoreClrSource.BUNDLED -> "Bundled in APK (.NET ${runtimeStatus.installedVersion})"
                                CoreClrSource.NONE -> "Not installed (Slim APK)"
                            },
                        )
                        RuntimeKeyValue(
                            "Native Host (JNI)",
                            if (runtimeStatus.nativeHostLoaded) "Loaded" else "Missing",
                        )
                        RuntimeKeyValue(
                            "libcoreclr.so",
                            if (runtimeStatus.libCoreClrPresent && runtimeStatus.probeError == null) {
                                "Verified"
                            } else {
                                runtimeStatus.probeError ?: "Not installed"
                            },
                        )

                        Spacer(modifier = Modifier.height(12.dp))
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Spacer(modifier = Modifier.height(10.dp))

                        coreClrOptions.forEach { option ->
                            val isThisInstalled = runtimeStatus.source == CoreClrSource.DOWNLOADED &&
                                runtimeStatus.installedVersion == option.version
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = option.label,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                    )
                                    Text(
                                        text = "~${option.approximateSizeMb} MB · NuGet (${option.rid})",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Button(
                                    enabled = !isInstalling && !isThisInstalled,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    onClick = {
                                        scope.launch {
                                            isInstalling = true
                                            installProgress = 0.02f
                                            val res = withContext(Dispatchers.IO) {
                                                runCatching {
                                                    coreClrManager.downloadAndInstall(option) { p, msg ->
                                                        installProgress = p
                                                        statusMessage = msg
                                                    }
                                                }
                                            }
                                            isInstalling = false
                                            installProgress = 0f
                                            res.onSuccess {
                                                onRefreshRuntime()
                                                statusMessage = "CoreCLR .NET ${option.version} ready!"
                                            }.onFailure { err ->
                                                statusMessage = "CoreCLR download failed: ${err.message}"
                                            }
                                        }
                                    },
                                ) {
                                    Text(if (isThisInstalled) "Installed" else "Download")
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(
                                onClick = { importNupkgLauncher.launch(arrayOf("*/*")) },
                                enabled = !isInstalling,
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Outlined.FolderZip, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Import .nupkg")
                            }
                            OutlinedButton(onClick = onRefreshRuntime) {
                                Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                            if (runtimeStatus.source == CoreClrSource.DOWNLOADED) {
                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            withContext(Dispatchers.IO) {
                                                coreClrManager.deleteDownloadedRuntime(abi.activeRuntimeAbi)
                                            }
                                            onRefreshRuntime()
                                            statusMessage = "Removed downloaded CoreCLR runtime."
                                        }
                                    },
                                    enabled = !isInstalling && !anyServerRunning,
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        contentColor = MaterialTheme.colorScheme.error,
                                    ),
                                ) {
                                    Icon(Icons.Outlined.DeleteOutline, contentDescription = "Remove", modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }

                item {
                    RuntimeSectionCard(title = "tModLoader Server Packages") {
                        Text(
                            text = "Packages installed via Installations are automatically detected here too.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(modifier = Modifier.height(8.dp))

                        if (installedTmlVersions.isEmpty()) {
                            Text(
                                text = "No tModLoader server package installed yet.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            installedTmlVersions.forEach { pkg ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = pkg.versionTag,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        Text(
                                            text = if (pkg.fromInstallationsManager) {
                                                "From Installations (${pkg.entryDll.name})"
                                            } else {
                                                "Imported / Direct (${pkg.entryDll.name})"
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    if (!pkg.fromInstallationsManager) {
                                        IconButton(
                                            onClick = {
                                                scope.launch {
                                                    withContext(Dispatchers.IO) {
                                                        packageManager.deleteInstalledTmlVersion(pkg.versionTag)
                                                    }
                                                    onRefreshRuntime()
                                                    statusMessage = "Removed ${pkg.versionTag}"
                                                }
                                            },
                                        ) {
                                            Icon(Icons.Outlined.DeleteOutline, contentDescription = "Remove")
                                        }
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = onOpenInstallations,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("Open Installations")
                            }
                            OutlinedButton(
                                onClick = { importZipLauncher.launch(arrayOf("application/zip", "*/*")) },
                                enabled = !isInstalling,
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Outlined.FolderZip, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Import ZIP")
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    isFetchingReleases = true
                                    statusMessage = "Fetching tModLoader releases from GitHub..."
                                    val result = withContext(Dispatchers.IO) {
                                        runCatching { packageManager.fetchRemoteTmlReleases(limit = 6) }
                                    }
                                    isFetchingReleases = false
                                    result.onSuccess { list ->
                                        remoteReleases = list
                                        statusMessage = "Found ${list.size} downloadable tModLoader release(s)."
                                    }.onFailure { err ->
                                        statusMessage = "GitHub fetch failed: ${err.message}"
                                    }
                                }
                            },
                            enabled = !isFetchingReleases && !isInstalling,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            if (isFetchingReleases) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Outlined.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Quick Fetch tModLoader From GitHub")
                        }

                        if (remoteReleases.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(10.dp))
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            Spacer(modifier = Modifier.height(6.dp))
                            remoteReleases.forEach { rel ->
                                val alreadyInstalled = installedTmlVersions.any {
                                    it.versionTag.removePrefix("v").equals(rel.tagName.removePrefix("v"), ignoreCase = true)
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(rel.tagName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                        val mb = rel.sizeBytes / (1024.0 * 1024.0)
                                        Text(
                                            text = String.format(Locale.US, "tModLoader.zip · %.1f MB", mb),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    TextButton(
                                        enabled = !isInstalling && !alreadyInstalled,
                                        onClick = {
                                            scope.launch {
                                                isInstalling = true
                                                installProgress = 0.02f
                                                val res = withContext(Dispatchers.IO) {
                                                    runCatching {
                                                        packageManager.downloadAndInstallRelease(rel) { p, msg ->
                                                            installProgress = p
                                                            statusMessage = msg
                                                        }
                                                    }
                                                }
                                                isInstalling = false
                                                installProgress = 0f
                                                res.onSuccess { installed ->
                                                    onRefreshRuntime()
                                                    statusMessage = "Installed tModLoader ${installed.versionTag}"
                                                }.onFailure { err ->
                                                    statusMessage = "Install failed: ${err.message}"
                                                }
                                            }
                                        },
                                    ) {
                                        Text(if (alreadyInstalled) "Installed" else "Install")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RuntimeSectionCard(
    title: String,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.8f)),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
private fun RuntimeKeyValue(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(modifier = Modifier.width(12.dp))
        Text(value, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
    }
}
