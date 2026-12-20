package com.tml.pockethoster.runtime

import android.content.Context
import com.tml.pockethoster.data.InstalledModItem
import com.tml.pockethoster.data.ModRepository
import com.tml.pockethoster.data.ServerModMemoryState

data class ModUpdateCandidate(
    val modId: String,
    val displayName: String,
    val workshopId: String,
    val installedVersion: String,
    val latestVersion: String,
    val isPlugin: Boolean,
)

/**
 * Checks installed Shared Library Steam Workshop mods for updates in a single batch Steam query
 * and downloads all pending updates without changing any server's active ON/OFF toggles.
 */
object WorkshopUpdateChecker {
    private const val CLOCK_SKEW_GRACE_MS = 5L * 60L * 1000L

    fun findAvailableUpdates(
        installedMods: List<InstalledModItem>,
        libraryMemory: ServerModMemoryState,
        remoteByWorkshopId: Map<String, WorkshopItemSummary>,
    ): List<ModUpdateCandidate> {
        val updates = mutableListOf<ModUpdateCandidate>()
        for (mod in installedMods) {
            val wid = mod.workshopId?.takeIf { it.isNotBlank() } ?: continue
            val remote = remoteByWorkshopId[wid] ?: continue
            val installedVer = mod.metadata?.version?.trim().orEmpty()
            val remoteVer = remote.workshopVersion.trim()
            val record = libraryMemory.recordForMod(mod.id)

            val versionNewer = remoteVer.isNotBlank() &&
                installedVer.isNotBlank() &&
                !remoteVer.equals(installedVer, ignoreCase = true) &&
                ModRepository.versionAtLeast(remoteVer, installedVer)

            val remoteUpdatedMs = remote.timeUpdatedSeconds * 1000L
            val installedAtMs = maxOf(record?.installedAtMillis ?: 0L, mod.file.lastModified())
            val timestampNewer = remoteUpdatedMs > 0L &&
                installedAtMs > 0L &&
                remoteUpdatedMs > installedAtMs + CLOCK_SKEW_GRACE_MS

            if (versionNewer || (remoteVer.isBlank() && timestampNewer)) {
                updates.add(
                    ModUpdateCandidate(
                        modId = mod.id,
                        displayName = mod.displayName,
                        workshopId = wid,
                        installedVersion = installedVer.ifBlank { "?" },
                        latestVersion = remoteVer.ifBlank { "Updated" },
                        isPlugin = mod.isPlugin,
                    ),
                )
            }
        }
        return updates.sortedBy { it.displayName.lowercase() }
    }

    fun checkLibraryUpdates(
        context: Context,
        installedMods: List<InstalledModItem>,
        libraryMemory: ServerModMemoryState,
    ): List<ModUpdateCandidate> {
        val workshopIds = installedMods.mapNotNull { it.workshopId?.takeIf(String::isNotBlank) }.distinct()
        if (workshopIds.isEmpty()) return emptyList()
        val remote = WorkshopBridgeClient.getBatchDetails(
            context = context,
            appId = WorkshopBridgeClient.APP_TMODLOADER,
            workshopIds = workshopIds,
        ).associateBy { it.id }
        return findAvailableUpdates(installedMods, libraryMemory, remote)
    }

    fun applyUpdates(
        context: Context,
        updates: List<ModUpdateCandidate>,
        activeServerId: String?,
        onProgress: (String) -> Unit,
    ): Pair<Int, List<String>> {
        var updatedCount = 0
        val failed = mutableListOf<String>()
        updates.forEachIndexed { idx, candidate ->
            val prefix = "[${idx + 1}/${updates.size}] "
            try {
                onProgress("${prefix}Downloading ${candidate.displayName}…")
                val dl = WorkshopBridgeClient.download(
                    context = context,
                    appId = WorkshopBridgeClient.APP_TMODLOADER,
                    workshopId = candidate.workshopId,
                ) { msg, _ -> onProgress("$prefix${candidate.displayName}: $msg") }
                WorkshopContentInstaller.installForServer(
                    context = context,
                    filesDir = context.filesDir,
                    serverId = activeServerId,
                    download = dl,
                    isPlugin = candidate.isPlugin,
                    autoEnable = false,
                )
                updatedCount++
            } catch (err: Throwable) {
                failed.add("${candidate.displayName}: ${err.message ?: err.javaClass.simpleName}")
            }
        }
        return updatedCount to failed
    }
}
