package com.tml.pockethoster.sync

import com.tml.pockethoster.data.ModRepository
import com.tml.pockethoster.data.ServerRuntimePaths
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.domain.TerrariaServerConfigGenerator
import com.tml.pockethoster.linux.MemoryAllocation
import java.io.File
import java.util.Locale

class ActiveSyncSession(
    val serverId: String,
    val groupId: String,
    val groupName: String,
    val leaseToken: String,
    val worldFileName: String,
    val worldName: String,
    val syncIntervalMinutes: Int,
    @Volatile var currentRevision: Int,
    @Volatile var lastUploadedSha256: String?,
    @Volatile var lastHeartbeatAtMillis: Long,
    @Volatile var lastAddressSent: String?,
)

/**
 * Coordinates cloud group hosting and world/mod synchronization between [SyncApiClient],
 * [SyncStore], [WorldSyncPacker], and Hoster's server storage.
 */
class ServerSyncCoordinator(
    private val filesDir: File,
    val store: SyncStore = SyncStore(filesDir),
    val api: SyncApiClient = SyncApiClient(store),
) {
    private val tempDir = File(File(filesDir, "sync"), "tmp")

    /**
     * Claims the group's exclusive host lease and pulls any newer cloud world/mod manifest before
     * Terraria/tModLoader launches. Returns null if [server] is not linked to a cloud group.
     */
    fun prepareForHost(
        server: ServerConfig,
        onLog: (String, Boolean) -> Unit,
    ): ActiveSyncSession? {
        val link = store.getLinkForServer(server.id) ?: return null
        if (store.loadSession() == null) {
            throw SyncApiException(
                401,
                "Server is linked to group '${link.groupName}', but you are not signed in (Settings → Cloud Group Sync).",
            )
        }

        val initialAddr = server.publicIp.takeIf { it.enabled }?.publicEndpoint()
        onLog("Cloud Sync: claiming host lock for '${link.groupName}'…", false)
        val claim = try {
            api.claimHost(link.groupId, address = initialAddr)
        } catch (err: SyncApiException) {
            if (err.statusCode == 409) {
                val host = err.conflictHost
                val who = host?.username ?: "another member"
                val where = host?.address?.let { " at $it" }.orEmpty()
                throw SyncApiException(
                    409,
                    "Group '${link.groupName}' is already hosted by $who$where — join them instead.",
                    conflictHost = host,
                )
            }
            throw err
        }

        var currentRev = claim.worldRevision
        var currentSha = link.localWorldSha256
        val worldFileName = TerrariaServerConfigGenerator.worldFileName(server)
        val worldsDir = ServerRuntimePaths.worldsDir(filesDir, server.id)
        val modConfigsDir = ServerRuntimePaths.modConfigsDir(filesDir, server.id)

        try {
            if (claim.worldRevision > 0) {
                val localWldExists = File(worldsDir, "$worldFileName.wld").isFile
                val needsPull = !localWldExists ||
                    claim.worldRevision != link.localWorldRevision ||
                    (claim.worldSha256 != null && claim.worldSha256 != link.localWorldSha256)

                if (needsPull) {
                    onLog("Cloud Sync: pulling world rev ${claim.worldRevision}…", false)
                    val dlFile = File(tempDir, "pull-${server.id}.zip")
                    try {
                        val res = api.downloadWorld(
                            groupId = link.groupId,
                            destFile = dlFile,
                            ifNoneMatchSha256 = if (localWldExists) link.localWorldSha256 else null,
                        )
                        if (!res.notModified) {
                            val extracted = WorldSyncPacker.extractWorldBundle(
                                zipFile = dlFile,
                                worldsDir = worldsDir,
                                modConfigsDir = if (server.software.supportsMods) modConfigsDir else null,
                                targetWorldFileName = worldFileName,
                            )
                            currentRev = res.revision.takeIf { it > 0 } ?: claim.worldRevision
                            currentSha = res.sha256 ?: WorldSyncPacker.sha256File(dlFile)
                            onLog(
                                "Cloud Sync: pulled rev $currentRev (${MemoryAllocation.formatBytes(res.sizeBytes)}, ${extracted.size} files).",
                                false,
                            )
                        } else {
                            currentRev = claim.worldRevision
                            currentSha = claim.worldSha256 ?: link.localWorldSha256
                            onLog("Cloud Sync: local world already matches rev $currentRev.", false)
                        }
                    } finally {
                        dlFile.delete()
                    }
                } else {
                    onLog("Cloud Sync: local world is up to date (rev ${claim.worldRevision}).", false)
                }
            } else {
                onLog("Cloud Sync: no cloud world yet — this session will upload the initial snapshot.", false)
            }

            var syncedModRev = link.localModManifestRevision
            if (server.software.supportsMods && claim.modManifestRevision > 0 && claim.modManifestRevision != link.localModManifestRevision) {
                val modSummary = pullModManifestIntoServer(server, link.groupId, onLog)
                syncedModRev = modSummary.revision
            }

            store.saveLink(
                link.copy(
                    localWorldRevision = currentRev,
                    localWorldSha256 = currentSha,
                    localModManifestRevision = syncedModRev,
                    lastSyncedAtMillis = System.currentTimeMillis(),
                ),
            )
        } catch (err: Exception) {
            runCatching { api.releaseHost(link.groupId, claim.leaseToken) }
            throw err
        }

        return ActiveSyncSession(
            serverId = server.id,
            groupId = link.groupId,
            groupName = link.groupName,
            leaseToken = claim.leaseToken,
            worldFileName = worldFileName,
            worldName = server.world.worldName,
            syncIntervalMinutes = link.syncIntervalMinutes,
            currentRevision = currentRev,
            lastUploadedSha256 = currentSha,
            lastHeartbeatAtMillis = System.currentTimeMillis(),
            lastAddressSent = initialAddr,
        )
    }

    /** Sends a lease heartbeat every 75s or immediately when the live FRP address changes. */
    fun heartbeatIfDue(
        session: ActiveSyncSession,
        liveAddress: String?,
        nowMillis: Long = System.currentTimeMillis(),
        onLog: (String, Boolean) -> Unit,
    ) {
        val addressChanged = liveAddress != null && liveAddress != session.lastAddressSent
        val due = nowMillis - session.lastHeartbeatAtMillis >= HEARTBEAT_INTERVAL_MS
        if (!due && !addressChanged) return

        runCatching {
            api.heartbeatHost(
                groupId = session.groupId,
                leaseToken = session.leaseToken,
                address = if (addressChanged) liveAddress else null,
            )
        }.onSuccess {
            session.lastHeartbeatAtMillis = nowMillis
            if (addressChanged) {
                session.lastAddressSent = liveAddress
                onLog("Cloud Sync: published live address $liveAddress to '${session.groupName}'.", false)
            }
        }.onFailure { err ->
            onLog("Cloud Sync: heartbeat warning (${err.message ?: err.javaClass.simpleName}).", true)
        }
    }

    /**
     * Packs and uploads the current world state if its SHA-256 changed since the last sync.
     * Safe to call after Terraria saves or right after the server exits cleanly.
     */
    fun uploadWorldNow(
        session: ActiveSyncSession,
        reason: String,
        onLog: (String, Boolean) -> Unit,
    ): Boolean {
        val worldsDir = ServerRuntimePaths.worldsDir(filesDir, session.serverId)
        val modConfigsDir = ServerRuntimePaths.modConfigsDir(filesDir, session.serverId)
        val outZip = File(tempDir, "push-${session.serverId}.zip")
        try {
            val packed = WorldSyncPacker.packWorldBundle(
                worldsDir = worldsDir,
                modConfigsDir = modConfigsDir.takeIf { it.isDirectory },
                worldFileName = session.worldFileName,
                outputZip = outZip,
            ) ?: return false

            if (packed.sha256 == session.lastUploadedSha256 && session.currentRevision > 0) {
                return false
            }

            val result = api.uploadWorld(
                groupId = session.groupId,
                leaseToken = session.leaseToken,
                bundle = packed,
                baseRevision = session.currentRevision,
                worldName = session.worldName,
            )
            session.currentRevision = result.revision
            session.lastUploadedSha256 = result.sha256

            store.getLinkForServer(session.serverId)?.let { existing ->
                store.saveLink(
                    existing.copy(
                        localWorldRevision = result.revision,
                        localWorldSha256 = result.sha256,
                        lastSyncedAtMillis = System.currentTimeMillis(),
                    ),
                )
            }
            if (!result.unchanged) {
                onLog(
                    "Cloud Sync ($reason): uploaded rev ${result.revision} (${MemoryAllocation.formatBytes(result.sizeBytes)}).",
                    false,
                )
            }
            return !result.unchanged
        } catch (err: SyncApiException) {
            if (err.statusCode == 429 && err.retryAfterSeconds != null) {
                onLog("Cloud Sync ($reason): cooldown (${err.retryAfterSeconds}s); will retry next cycle.", false)
            } else {
                onLog("Cloud Sync ($reason) failed: ${err.message}", true)
            }
            return false
        } catch (err: Exception) {
            onLog("Cloud Sync ($reason) failed: ${err.message ?: err.javaClass.simpleName}", true)
            return false
        } finally {
            outZip.delete()
        }
    }

    /** Uploads one final world snapshot (when requested) and releases the exclusive host lease. */
    fun releaseSession(
        session: ActiveSyncSession,
        uploadFinalWorld: Boolean,
        onLog: (String, Boolean) -> Unit,
    ) {
        if (uploadFinalWorld) {
            uploadWorldNow(session, reason = "final stop", onLog = onLog)
        }
        runCatching {
            api.releaseHost(session.groupId, session.leaseToken)
        }.onSuccess {
            onLog("Cloud Sync: released host lock for '${session.groupName}'.", false)
        }.onFailure { err ->
            onLog("Cloud Sync: release notice (${err.message ?: err.javaClass.simpleName}).", true)
        }
    }

    /** Manual pull from Server Settings (does not claim host lease). */
    fun pullLatestToServer(server: ServerConfig): String {
        val link = store.getLinkForServer(server.id)
            ?: throw IllegalStateException("Server is not linked to a cloud group")
        val worldFileName = TerrariaServerConfigGenerator.worldFileName(server)
        val worldsDir = ServerRuntimePaths.worldsDir(filesDir, server.id)
        val modConfigsDir = ServerRuntimePaths.modConfigsDir(filesDir, server.id)
        val dlFile = File(tempDir, "manual-pull-${server.id}.zip")
        val notes = mutableListOf<String>()

        var nextRev = link.localWorldRevision
        var nextSha = link.localWorldSha256
        try {
            val localWldExists = File(worldsDir, "$worldFileName.wld").isFile
            val dl = api.downloadWorld(
                groupId = link.groupId,
                destFile = dlFile,
                ifNoneMatchSha256 = if (localWldExists) link.localWorldSha256 else null,
            )
            if (dl.notModified) {
                notes += "World already up to date (rev ${dl.revision})"
            } else {
                val files = WorldSyncPacker.extractWorldBundle(
                    zipFile = dlFile,
                    worldsDir = worldsDir,
                    modConfigsDir = if (server.software.supportsMods) modConfigsDir else null,
                    targetWorldFileName = worldFileName,
                )
                nextRev = dl.revision
                nextSha = dl.sha256 ?: WorldSyncPacker.sha256File(dlFile)
                notes += "Pulled world rev $nextRev (${files.size} files)"
            }
        } catch (err: SyncApiException) {
            if (err.statusCode == 404) {
                notes += "No cloud world snapshot yet"
            } else {
                throw err
            }
        } finally {
            dlFile.delete()
        }

        var nextModRev = link.localModManifestRevision
        if (server.software.supportsMods) {
            val modLogs = mutableListOf<String>()
            val modResp = pullModManifestIntoServer(server, link.groupId) { msg, _ -> modLogs += msg }
            nextModRev = modResp.revision
            if (modLogs.isNotEmpty()) notes += modLogs.last().removePrefix("Cloud Sync: ")
        }

        store.saveLink(
            link.copy(
                localWorldRevision = nextRev,
                localWorldSha256 = nextSha,
                localModManifestRevision = nextModRev,
                lastSyncedAtMillis = System.currentTimeMillis(),
            ),
        )
        return notes.joinToString(" · ")
    }

    /** Manual push of the local server's mod manifest (and custom non-Workshop `.tmod` blobs) to its group. */
    fun pushModManifestFromServer(server: ServerConfig): String {
        val link = store.getLinkForServer(server.id)
            ?: throw IllegalStateException("Server is not linked to a cloud group")
        if (!server.software.supportsMods) {
            throw IllegalStateException("Vanilla Terraria servers do not use mods")
        }
        val modRepo = ModRepository(
            modsDir = ServerRuntimePaths.modsDir(filesDir, server.id),
            libraryDir = ServerRuntimePaths.sharedModsLibraryDir(filesDir),
        )
        val installed = modRepo.listMods()
        val enabledItems = installed.filter { it.enabled }
        val enabledIds = enabledItems.map { it.id }
        val workshopIds = enabledItems.mapNotNull { it.workshopId?.trim()?.takeIf { id -> id.matches(Regex("\\d+")) } }.distinct()
        val customMods = mutableListOf<SyncCustomMod>()

        enabledItems.filter { it.workshopId.isNullOrBlank() && it.file.isFile }.forEach { mod ->
            val sha = WorldSyncPacker.sha256File(mod.file)
            api.uploadCustomMod(link.groupId, mod.file, sha)
            customMods += SyncCustomMod(name = mod.fileName, sha256 = sha, sizeBytes = mod.file.length())
        }

        val resp = api.putMods(
            groupId = link.groupId,
            manifest = SyncModManifest(enabled = enabledIds, workshopIds = workshopIds, customMods = customMods),
            software = "tmodloader",
            softwareVersion = server.version,
        )
        store.saveLink(link.copy(localModManifestRevision = resp.revision, lastSyncedAtMillis = System.currentTimeMillis()))
        return "Pushed mod manifest rev ${resp.revision} (${enabledIds.size} enabled, ${workshopIds.size} Workshop, ${customMods.size} custom)"
    }

    private fun pullModManifestIntoServer(
        server: ServerConfig,
        groupId: String,
        onLog: (String, Boolean) -> Unit,
    ): SyncModManifestResponse {
        val resp = api.getMods(groupId)
        val manifest = resp.manifest
        if (resp.revision == 0 && manifest.enabled.isEmpty() && manifest.customMods.isEmpty()) {
            return resp
        }
        val libraryDir = ServerRuntimePaths.sharedModsLibraryDir(filesDir).apply { mkdirs() }
        val modRepo = ModRepository(
            modsDir = ServerRuntimePaths.modsDir(filesDir, server.id),
            libraryDir = libraryDir,
        )

        var downloadedCustom = 0
        manifest.customMods.forEach { custom ->
            val target = File(libraryDir, custom.name)
            val alreadyValid = target.isFile && runCatching { WorldSyncPacker.sha256File(target) == custom.sha256 }.getOrDefault(false)
            if (!alreadyValid) {
                api.downloadCustomMod(groupId, custom.sha256, target)
                downloadedCustom++
            }
        }

        modRepo.replaceEnabledIds(manifest.enabled)
        val installedLower = modRepo.listMods().map { it.id.lowercase(Locale.US) }.toSet()
        val missingMods = manifest.enabled.filter { it.lowercase(Locale.US) !in installedLower }
        if (missingMods.isNotEmpty()) {
            onLog(
                "Cloud Sync: missing ${missingMods.size} mod(s) (${missingMods.take(4).joinToString(", ")}). Open Mods → Workshop to install Workshop IDs: ${manifest.workshopIds.take(5).joinToString(", ")}.",
                true,
            )
        } else {
            onLog(
                "Cloud Sync: synced modpack rev ${resp.revision} (${manifest.enabled.size} enabled${if (downloadedCustom > 0) ", $downloadedCustom custom downloaded" else ""}).",
                false,
            )
        }
        return resp
    }

    companion object {
        private const val HEARTBEAT_INTERVAL_MS = 75_000L
    }
}
