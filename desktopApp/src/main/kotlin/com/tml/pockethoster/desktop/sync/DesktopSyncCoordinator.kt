package com.tml.pockethoster.desktop.sync

import com.tml.pockethoster.desktop.DesktopPaths
import com.tml.pockethoster.desktop.mods.DesktopModMemoryStore
import com.tml.pockethoster.desktop.mods.DesktopModRepository
import com.tml.pockethoster.desktop.mods.DesktopWorkshopBridge
import com.tml.pockethoster.desktop.mods.TmodReader
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.domain.TerrariaServerConfigText
import java.io.File
import java.util.UUID

/** Active cloud hosting lease held while a linked server is running on PC. */
class DesktopActiveSyncSession(
    val server: ServerConfig,
    val link: ServerSyncLink,
    val leaseToken: String,
    val leaseTtlSeconds: Int,
    @Volatile var lastWorldRevision: Int,
    @Volatile var lastWorldSha256: String?,
    @Volatile var lastHeartbeatAtMillis: Long = System.currentTimeMillis(),
    @Volatile var lastPeriodicUploadAtMillis: Long = System.currentTimeMillis(),
    @Volatile var advertisedAddress: String? = null,
)

/**
 * Orchestrates automatic Cloud Sync for Desktop servers (matching Android's ServerSyncCoordinator):
 * - Pre-start: claims exclusive host lease, downloads newer world + ModConfigs, installs Workshop
 *   AND custom (non-Workshop) `.tmod` files, and applies enabled mod manifest.
 * - While running: sends host lease heartbeats and optional periodic world uploads (`syncIntervalMinutes`).
 * - Post-stop: uploads latest world bundle + mod manifest + custom `.tmod` files and releases lease.
 */
class DesktopSyncCoordinator(
    private val paths: DesktopPaths,
    val store: SyncStore = SyncStore(paths.syncRootDir),
    val api: SyncApiClient = SyncApiClient(store),
    private val workshop: DesktopWorkshopBridge? = null,
) {
    /** Called before launching a linked server. Returns null if the server is unlinked or signed out. */
    fun prepareForHost(
        server: ServerConfig,
        publicAddress: String?,
        log: (String, Boolean) -> Unit,
    ): DesktopActiveSyncSession? {
        val link = store.getLinkForServer(server.id) ?: return null
        if (store.loadSession() == null) {
            log("[Cloud Sync] Linked to ${link.groupName}, but not signed in — starting locally.", false)
            return null
        }

        log("[Cloud Sync] Claiming host lease for '${link.groupName}'…", false)
        val claim = try {
            api.claimHost(link.groupId, address = publicAddress)
        } catch (e: SyncApiException) {
            if (e.statusCode == 409 && e.conflictHost?.active == true) {
                val hostName = e.conflictHost.username ?: "another member"
                val addrHint = e.conflictHost.address?.takeIf { it.isNotBlank() }?.let { " Join via $it." }.orEmpty()
                throw IllegalStateException("Cannot start: '$hostName' is already hosting '${link.groupName}'.$addrHint")
            }
            log("[Cloud Sync] Host lease warning (${e.message}) — continuing locally.", true)
            return null
        } catch (e: Throwable) {
            log("[Cloud Sync] Network error claiming lease (${e.message}) — continuing locally.", true)
            return null
        }

        var localRev = link.localWorldRevision
        var localSha = link.localWorldSha256
        var localModRev = link.localModManifestRevision

        try {
            // Pull newer world bundle if cloud revision is ahead or local world is missing
            val worldsDir = paths.worldsDir(server.id).apply { mkdirs() }
            val modConfigsDir = paths.modConfigsDir(server.id).apply { mkdirs() }
            val worldFileName = TerrariaServerConfigText.worldFileName(server)
            val localWorldExists = WorldSyncPacker.resolveWorldFile(worldsDir, worldFileName) != null

            if (claim.worldRevision > 0 && (claim.worldRevision > localRev || !localWorldExists || claim.worldSha256 != localSha)) {
                log("[Cloud Sync] Downloading cloud world rev #${claim.worldRevision}…", false)
                val tmpZip = File(paths.runDir.apply { mkdirs() }, "sync-pull-${UUID.randomUUID()}.zip")
                try {
                    val dl = api.downloadWorld(
                        groupId = link.groupId,
                        destFile = tmpZip,
                        ifNoneMatchSha256 = if (localWorldExists) localSha else null,
                    )
                    if (!dl.notModified && tmpZip.isFile) {
                        WorldSyncPacker.extractWorldBundle(tmpZip, worldsDir, modConfigsDir)
                        localRev = dl.revision
                        localSha = dl.sha256
                        log("[Cloud Sync] Synced world rev #$localRev.", false)
                    }
                } finally {
                    tmpZip.delete()
                }
            }

            // Pull mods (Workshop + custom .tmod files) if tModLoader and cloud manifest is ahead
            if (server.software == ServerSoftware.TMODLOADER && claim.modManifestRevision > localModRev) {
                localModRev = pullModsIntoServer(link.groupId, server, log)
            }

            val updatedLink = link.copy(
                localWorldRevision = localRev,
                localWorldSha256 = localSha,
                localModManifestRevision = localModRev,
                lastSyncedAtMillis = System.currentTimeMillis(),
            )
            store.saveLink(updatedLink)

            return DesktopActiveSyncSession(
                server = server,
                link = updatedLink,
                leaseToken = claim.leaseToken,
                leaseTtlSeconds = claim.leaseTtlSeconds.coerceAtLeast(60),
                lastWorldRevision = localRev,
                lastWorldSha256 = localSha,
                advertisedAddress = publicAddress,
            )
        } catch (e: Throwable) {
            runCatching { api.releaseHost(link.groupId, claim.leaseToken) }
            throw e
        }
    }

    /** Sends lease heartbeat if due, and returns true if a periodic save + upload is due. */
    fun heartbeatAndCheckPeriodicUpload(
        session: DesktopActiveSyncSession,
        publicAddress: String?,
        log: (String, Boolean) -> Unit,
    ): Boolean {
        val now = System.currentTimeMillis()
        val hbIntervalMs = ((session.leaseTtlSeconds * 1000L) / 2L).coerceIn(30_000L, 120_000L)
        val addrChanged = !publicAddress.isNullOrBlank() && publicAddress != session.advertisedAddress
        if (addrChanged || now - session.lastHeartbeatAtMillis >= hbIntervalMs) {
            runCatching {
                api.heartbeatHost(session.link.groupId, session.leaseToken, address = publicAddress ?: session.advertisedAddress)
                session.lastHeartbeatAtMillis = now
                if (!publicAddress.isNullOrBlank()) session.advertisedAddress = publicAddress
            }.onFailure { err ->
                log("[Cloud Sync] Heartbeat warning: ${err.message}", true)
            }
        }
        val intervalMins = session.link.syncIntervalMinutes
        return intervalMins > 0 && (now - session.lastPeriodicUploadAtMillis >= intervalMins * 60_000L)
    }

    /** Packs & uploads the current world (and optionally mods + custom .tmod files). */
    fun uploadWorldAndMods(
        session: DesktopActiveSyncSession,
        includeMods: Boolean,
        log: (String, Boolean) -> Unit,
    ) {
        val server = session.server
        val tmpZip = File(paths.runDir.apply { mkdirs() }, "sync-push-${UUID.randomUUID()}.zip")
        try {
            val packed = WorldSyncPacker.packWorldBundle(
                worldsDir = paths.worldsDir(server.id),
                modConfigsDir = paths.modConfigsDir(server.id),
                worldFileName = TerrariaServerConfigText.worldFileName(server),
                outputZip = tmpZip,
            )
            if (packed != null) {
                if (packed.sha256 != session.lastWorldSha256) {
                    val upload = api.uploadWorld(
                        groupId = session.link.groupId,
                        leaseToken = session.leaseToken,
                        bundle = packed,
                        baseRevision = session.lastWorldRevision,
                        worldName = server.world.worldName,
                    )
                    session.lastWorldRevision = upload.revision
                    session.lastWorldSha256 = upload.sha256
                    log("[Cloud Sync] Uploaded world rev #${upload.revision} (${upload.sizeBytes / 1024L} KB).", false)
                }
            }
            var modRev = session.link.localModManifestRevision
            if (includeMods && server.software == ServerSoftware.TMODLOADER) {
                modRev = pushModsFromServer(session.link.groupId, server, session.leaseToken, log)
            }
            session.lastPeriodicUploadAtMillis = System.currentTimeMillis()
            store.saveLink(
                session.link.copy(
                    localWorldRevision = session.lastWorldRevision,
                    localWorldSha256 = session.lastWorldSha256,
                    localModManifestRevision = modRev,
                    lastSyncedAtMillis = System.currentTimeMillis(),
                ),
            )
        } catch (e: Throwable) {
            log("[Cloud Sync] Upload warning: ${e.message}", true)
        } finally {
            tmpZip.delete()
        }
    }

    fun releaseSession(session: DesktopActiveSyncSession, log: (String, Boolean) -> Unit) {
        runCatching {
            api.releaseHost(session.link.groupId, session.leaseToken)
            log("[Cloud Sync] Released host lease for '${session.link.groupName}'.", false)
        }.onFailure { err ->
            log("[Cloud Sync] Lease release warning: ${err.message}", true)
        }
    }

    /** Downloads Workshop + custom `.tmod` mods from a group and applies enabled.json to [server]. */
    fun pullModsIntoServer(
        groupId: String,
        server: ServerConfig,
        log: (String, Boolean) -> Unit = { _, _ -> },
    ): Int {
        val manifestResp = api.getMods(groupId)
        val manifest = manifestResp.manifest
        val libDir = paths.sharedModsLibraryDir.apply { mkdirs() }
        val srvModsDir = paths.modsDir(server.id).apply { mkdirs() }
        val libMem = DesktopModMemoryStore(libDir).load()
        val installedWids = libMem.workshopRecords.values.map { it.workshopId }.toSet()

        val missingWids = manifest.workshopIds.filter { it.isNotBlank() && it !in installedWids }
        val bridge = workshop
        if (missingWids.isNotEmpty() && bridge != null && bridge.isBridgeAvailable()) {
            missingWids.forEachIndexed { idx, wid ->
                log("[Cloud Sync] Downloading Workshop mod #${wid} (${idx + 1}/${missingWids.size})…", false)
                runCatching {
                    val dl = bridge.download(DesktopWorkshopBridge.APP_TMODLOADER, wid) { msg, _ -> log("[Cloud Sync] Mod #$wid: $msg", false) }
                    bridge.installDownload(dl, server.id, isPlugin = false, autoEnable = false)
                }.onFailure { err ->
                    log("[Cloud Sync] Workshop mod #$wid skipped: ${err.message}", true)
                }
            }
        }

        // Download any custom (non-Workshop) .tmod files referenced in the manifest
        manifest.customMods.forEach { custom ->
            val safeName = safeCustomModName(custom.name) ?: return@forEach
            val dest = File(libDir, safeName)
            val alreadyMatches = dest.isFile && runCatching { WorldSyncPacker.sha256File(dest) }.getOrNull() == custom.sha256
            if (!alreadyMatches) {
                log("[Cloud Sync] Downloading custom mod $safeName…", false)
                runCatching {
                    api.downloadCustomMod(groupId, custom.sha256, dest)
                }.onFailure { err ->
                    log("[Cloud Sync] Custom mod $safeName failed: ${err.message}", true)
                }
            }
        }

        if (manifest.enabled.isNotEmpty()) {
            val repo = DesktopModRepository(srvModsDir, libDir)
            repo.replaceEnabledIds(manifest.enabled)
            repo.syncEnabledModsToServerDir(manifest.enabled)
        }
        return manifestResp.revision
    }

    /** Uploads enabled mod list, Workshop IDs, AND any custom (non-Workshop) `.tmod` files. */
    fun pushModsFromServer(
        groupId: String,
        server: ServerConfig,
        leaseToken: String,
        log: (String, Boolean) -> Unit = { _, _ -> },
    ): Int {
        val libDir = paths.sharedModsLibraryDir.apply { mkdirs() }
        val srvModsDir = paths.modsDir(server.id).apply { mkdirs() }
        val modRepo = DesktopModRepository(srvModsDir, libDir)
        val enabledIds = modRepo.readEnabledIds()
        val libMem = DesktopModMemoryStore(libDir).load()
        val wids = mutableListOf<String>()
        val customMods = mutableListOf<SyncCustomMod>()

        val modFileIndex = buildModFileIndex(srvModsDir, libDir)
        enabledIds.forEach { modId ->
            val wid = libMem.recordForMod(modId)?.workshopId?.takeIf { it.isNotBlank() }
            if (wid != null) {
                if (wid !in wids) wids += wid
            } else {
                val modFile = modFileIndex[modId.lowercase()]
                if (modFile != null && modFile.isFile) {
                    val sha = runCatching { WorldSyncPacker.sha256File(modFile) }.getOrNull()
                    if (sha != null) {
                        log("[Cloud Sync] Uploading custom mod ${modFile.name}…", false)
                        runCatching {
                            api.uploadCustomMod(groupId = groupId, file = modFile, sha256 = sha, leaseToken = leaseToken)
                            customMods += SyncCustomMod(name = modFile.name, sha256 = sha, sizeBytes = modFile.length())
                        }.onFailure { err ->
                            log("[Cloud Sync] Custom mod ${modFile.name} skipped: ${err.message}", true)
                        }
                    }
                }
            }
        }

        val resp = api.putMods(
            groupId = groupId,
            manifest = SyncModManifest(enabled = enabledIds, workshopIds = wids, customMods = customMods),
            software = "tmodloader",
            softwareVersion = server.version,
            leaseToken = leaseToken,
        )
        return resp.revision
    }

    private fun buildModFileIndex(vararg dirs: File): Map<String, File> {
        val out = LinkedHashMap<String, File>()
        for (dir in dirs) {
            dir.listFiles()?.filter { it.isFile && it.name.endsWith(".tmod", ignoreCase = true) }?.forEach { f ->
                val meta = runCatching { TmodReader.readCached(f) }.getOrNull()
                val key = (meta?.name?.ifBlank { f.nameWithoutExtension } ?: f.nameWithoutExtension).lowercase()
                out.putIfAbsent(key, f)
            }
        }
        return out
    }

    private fun safeCustomModName(raw: String): String? {
        val clean = File(raw).name.trim()
        if (clean.isEmpty() || clean.contains("..") || !clean.endsWith(".tmod", ignoreCase = true)) return null
        return clean
    }
}
