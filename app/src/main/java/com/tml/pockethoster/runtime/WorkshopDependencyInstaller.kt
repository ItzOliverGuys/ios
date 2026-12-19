package com.tml.pockethoster.runtime

import android.content.Context
import com.tml.pockethoster.data.ModRepository
import com.tml.pockethoster.data.ServerModMemoryStore
import com.tml.pockethoster.data.ServerRuntimePaths
import com.tml.pockethoster.provider.ServerDocumentsProvider
import java.util.Locale

data class DependencyDownloadSummary(
    val installedModIds: List<String>,
    val failedDependencies: Map<String, String>,
) {
    val allSucceeded: Boolean get() = failedDependencies.isEmpty()

    fun summaryMessage(): String = when {
        installedModIds.isNotEmpty() && failedDependencies.isEmpty() ->
            "Downloaded ${installedModIds.size} dependency(s): ${installedModIds.joinToString(", ")}"
        installedModIds.isNotEmpty() ->
            "Downloaded ${installedModIds.size} (${installedModIds.joinToString(", ")}); " +
                "failed: ${failedDependencies.entries.joinToString { "${it.key} (${it.value})" }}"
        failedDependencies.isNotEmpty() ->
            "Could not download: ${failedDependencies.entries.joinToString { "${it.key} (${it.value})" }}"
        else -> "All dependencies are already installed."
    }
}

/**
 * Resolves and downloads missing tModLoader mod dependencies straight from Steam Workshop
 * into the Shared Mod Library (`filesDir/mods-library/`), including transitive Steam children,
 * and optionally activates them for the target server.
 */
object WorkshopDependencyInstaller {
    fun downloadDependencies(
        context: Context,
        dependencyNames: Collection<String>,
        serverId: String?,
        enableForServer: Boolean,
        onProgress: (String) -> Unit,
    ): DependencyDownloadSummary {
        val filesDir = context.filesDir
        val libraryDir = ServerRuntimePaths.sharedModsLibraryDir(filesDir).apply { mkdirs() }
        val libMemory = ServerModMemoryStore(libraryDir).load()
        val distinctDeps = dependencyNames
            .map { it.substringBefore('@').trim() }
            .filter { it.isNotBlank() }
            .distinctBy { it.lowercase(Locale.US) }

        val installedIds = mutableListOf<String>()
        val failed = linkedMapOf<String, String>()
        val downloadedWorkshopIds = mutableSetOf<String>()

        distinctDeps.forEachIndexed { idx, depName ->
            val prefix = if (distinctDeps.size > 1) "[${idx + 1}/${distinctDeps.size}] " else ""
            try {
                onProgress("${prefix}Looking up $depName on Steam Workshop…")
                val match = resolveWorkshopMod(context, depName)
                    ?: throw IllegalStateException("Not found on Steam Workshop")

                // Download transitive Workshop dependencies first
                for (childId in match.dependencyIds.distinct()) {
                    if (childId in downloadedWorkshopIds ||
                        libMemory.isWorkshopItemInstalled(WorkshopBridgeClient.APP_TMODLOADER, childId)
                    ) {
                        continue
                    }
                    onProgress("${prefix}Downloading sub-dependency #$childId…")
                    val childDl = WorkshopBridgeClient.download(
                        context = context,
                        appId = WorkshopBridgeClient.APP_TMODLOADER,
                        workshopId = childId,
                    ) { msg, _ -> onProgress("${prefix}$msg") }
                    val childRes = WorkshopContentInstaller.installForServer(
                        context = context,
                        filesDir = filesDir,
                        serverId = serverId,
                        download = childDl,
                        isPlugin = false,
                        autoEnable = false,
                    )
                    downloadedWorkshopIds.add(childId)
                    childRes.installedModId?.let { installedIds.add(it) }
                }

                // Download the requested dependency itself
                val dl = WorkshopBridgeClient.download(
                    context = context,
                    appId = WorkshopBridgeClient.APP_TMODLOADER,
                    workshopId = match.id,
                ) { msg, _ -> onProgress("${prefix}$depName: $msg") }

                val res = WorkshopContentInstaller.installForServer(
                    context = context,
                    filesDir = filesDir,
                    serverId = serverId,
                    download = dl,
                    isPlugin = false,
                    autoEnable = false,
                )
                downloadedWorkshopIds.add(match.id)
                val canonicalId = res.installedModId ?: depName
                installedIds.add(canonicalId)
            } catch (err: Throwable) {
                failed[depName] = err.message ?: err.javaClass.simpleName
            }
        }

        // Enable installed dependencies for this server if requested
        if (enableForServer && serverId != null && installedIds.isNotEmpty()) {
            val repo = ModRepository(ServerRuntimePaths.modsDir(filesDir, serverId), libraryDir)
            installedIds.distinct().forEach { id ->
                repo.setModEnabled(id, enable = true)
            }
            runCatching { ServerDocumentsProvider.notifyAll(context) }
        }

        return DependencyDownloadSummary(
            installedModIds = installedIds.distinct(),
            failedDependencies = failed,
        )
    }

    private fun resolveWorkshopMod(context: Context, depName: String): WorkshopItemSummary? {
        // 1. Exact tModLoader internal-name lookup (kvtags["name"] == depName)
        runCatching { WorkshopBridgeClient.findModByInternalName(context, depName) }
            .getOrNull()
            ?.let { return it }

        // 2. Fallback search sorted by total subscriptions, matching internalName or compact title
        val result = WorkshopBridgeClient.query(
            context = context,
            appId = WorkshopBridgeClient.APP_TMODLOADER,
            sort = "subscriptions",
            page = 1,
            pageSize = 15,
            search = depName,
            version = "1.4.4",
        )
        val targetCompact = compact(depName)
        val candidate = result.items.firstOrNull {
            it.internalName.equals(depName, ignoreCase = true)
        } ?: result.items.firstOrNull {
            compact(it.internalName) == targetCompact || compact(it.title) == targetCompact
        } ?: result.items.firstOrNull {
            compact(it.title).startsWith(targetCompact)
        } ?: return null

        // Fetch full details so dependencyIds are populated
        return runCatching {
            WorkshopBridgeClient.getDetails(context, WorkshopBridgeClient.APP_TMODLOADER, candidate.id)
        }.getOrDefault(candidate)
    }

    private fun compact(raw: String): String =
        raw.lowercase(Locale.US).replace(Regex("[^a-z0-9]"), "")
}
