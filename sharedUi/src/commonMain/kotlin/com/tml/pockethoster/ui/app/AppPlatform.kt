package com.tml.pockethoster.ui.app

import com.tml.pockethoster.domain.DependencyReport
import com.tml.pockethoster.domain.ServerConfig

/**
 * What the shared app shell ([PocketHosterApp]) needs from the platform beyond the [Engine].
 * Every desktop-only capability has an iOS-safe default so `:composeApp` needs zero changes.
 */
interface AppPlatform {
    val displayName: String
    val appVersionLabel: String get() = "v0.14.5"
    val appUpdaterSupported: Boolean get() = false
    fun checkForAppUpdate(onDone: (AppUpdateCheckResult) -> Unit) =
        onDone(AppUpdateCheckResult.UpToDate(appVersionLabel))
    fun downloadAndApplyUpdate(
        update: AppUpdateInfo,
        onProgress: (bytesDone: Long, bytesTotal: Long) -> Unit,
        onDone: (String?) -> Unit,
    ) = onDone("In-app updates are not available on $displayName.")
    val tModLoaderSupported: Boolean
    val forceStopSupported: Boolean
    val memoryAllocationSupported: Boolean
    val maxMemoryMb: Int get() = 4096
    val singleSessionTml: Boolean get() = true
    val fileOperationsSupported: Boolean
    val profilesPersisted: Boolean
    val publicIpSupported: Boolean get() = false

    fun testRelay(onDone: (Boolean, String) -> Unit) = onDone(false, "Not available on $displayName.")

    val worldSnapshotsSupported: Boolean get() = false
    fun listWorldSnapshots(server: ServerConfig): List<WorldSnapshotInfo> = emptyList()
    fun createWorldSnapshot(server: ServerConfig, automatic: Boolean): String? = "Not available on $displayName."
    fun restoreWorldSnapshot(server: ServerConfig, snapshotId: String): String? = "Not available on $displayName."
    fun deleteWorldSnapshot(server: ServerConfig, snapshotId: String): String? = "Not available on $displayName."
    fun worldFileExists(server: ServerConfig): Boolean = true

    val importExportSupported: Boolean get() = false
    val openInSystemExplorerSupported: Boolean get() = false
    fun openInSystemExplorer(serverId: String, path: List<String> = emptyList()): String? =
        "Not available on $displayName."

    val zipSupported: Boolean get() = false
    fun createZipArchive(serverId: String, parent: List<String>, itemNames: List<String>, archiveName: String): String? =
        "Not available on $displayName."
    fun extractZipArchive(serverId: String, path: List<String>): String? =
        "Not available on $displayName."

    val tmlZipImportSupported: Boolean get() = false
    fun importTmlZip(onDone: (String?) -> Unit) = onDone("Not available on $displayName.")

    fun enabledModCount(serverId: String): Int? = null
    fun checkModDependencies(server: ServerConfig): DependencyReport = DependencyReport.EMPTY
    fun enableMods(server: ServerConfig, modIds: List<String>): String? = "Not available on $displayName."

    fun loadHomeSyncBadges(): Map<String, HomeSyncBadge> = emptyMap()
    fun refreshHomeSyncBadges(onDone: (Map<String, HomeSyncBadge>) -> Unit) = onDone(loadHomeSyncBadges())

    fun serverFolderEntries(serverId: String): List<ServerFileEntry>
    fun lanEndpoint(port: Int): String?
    fun loadServers(): List<ServerConfig> = emptyList()
    fun saveServer(server: ServerConfig): String? = null
    fun deleteServer(serverId: String): String? = null
    fun listServerFolder(serverId: String, path: List<String>): List<ServerFileEntry> =
        if (path.isEmpty()) serverFolderEntries(serverId) else emptyList()
    fun readTextFile(serverId: String, path: List<String>): TextFileResult =
        TextFileResult.Failed("Not available on $displayName yet.")
    fun writeTextFile(serverId: String, path: List<String>, text: String): String? = "Not available on $displayName yet."
    fun createFolder(serverId: String, parent: List<String>, name: String): String? = "Not available on $displayName yet."
    fun createTextFile(serverId: String, parent: List<String>, name: String): String? = "Not available on $displayName yet."
    fun renameItem(serverId: String, path: List<String>, newName: String): String? = "Not available on $displayName yet."
    fun deleteItem(serverId: String, path: List<String>): String? = "Not available on $displayName yet."
    fun importInto(serverId: String, parent: List<String>, onDone: (String?) -> Unit) = onDone("Not available on $displayName yet.")
    fun exportItem(serverId: String, path: List<String>, onDone: (String?) -> Unit) = onDone("Not available on $displayName yet.")
}

data class HomeSyncBadge(
    val groupId: String,
    val groupName: String,
    val hostedByOtherUsername: String? = null,
    val hostedByOtherAddress: String? = null,
    val syncIntervalMinutes: Int = 10,
)

data class ServerFileEntry(
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long?,
    val children: List<ServerFileEntry> = emptyList(),
    val childCount: Int? = null,
)

sealed class TextFileResult {
    data class Text(val text: String) : TextFileResult()
    data class TooLarge(val sizeBytes: Long, val limitBytes: Long) : TextFileResult()
    data object NotText : TextFileResult()
    data class Failed(val reason: String) : TextFileResult()
}

const val AUTO_SNAPSHOTS_KEPT = 5

data class WorldSnapshotInfo(
    val id: String,
    val createdAtMs: Long,
    val automatic: Boolean,
    val sizeBytes: Long,
    val fileCount: Int,
)

/** Metadata for a newer PC release discovered from GitHub Releases. */
data class AppUpdateInfo(
    val versionLabel: String,
    val packageVersion: String,
    val releaseNotes: String,
    val assetName: String,
    val downloadUrl: String,
    val releaseUrl: String,
    val sizeBytes: Long,
)

sealed class AppUpdateCheckResult {
    data class UpToDate(val currentVersion: String) : AppUpdateCheckResult()
    data class UpdateAvailable(val update: AppUpdateInfo) : AppUpdateCheckResult()
    data class Failed(val reason: String) : AppUpdateCheckResult()
}
