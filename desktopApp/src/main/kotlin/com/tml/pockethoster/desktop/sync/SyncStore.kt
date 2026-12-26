package com.tml.pockethoster.desktop.sync

import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/**
 * Multi-process-safe file persistence for Cloud Sync under `<filesDir>/sync/`.
 *
 * Stored outside `filesDir/servers/` so [com.tml.pockethoster.provider.ServerDocumentsProvider]
 * can never expose auth tokens or refresh tokens to other apps, and uses atomic temp-file renames
 * so the UI process and `:server` process always see consistent snapshots.
 */
class SyncStore(filesDir: File) {
    private val syncDir = File(filesDir, "sync")
    private val configFile = File(syncDir, "config.json")
    private val sessionFile = File(syncDir, "session.json")
    private val linksFile = File(syncDir, "links.json")

    fun getServerUrl(): String {
        if (!configFile.isFile) return DEFAULT_SYNC_SERVER_URL
        return runCatching {
            val url = JSONObject(configFile.readText(Charsets.UTF_8)).optString("serverUrl").trim()
            normalizeUrl(url).ifEmpty { DEFAULT_SYNC_SERVER_URL }
        }.getOrDefault(DEFAULT_SYNC_SERVER_URL)
    }

    fun setServerUrl(url: String): String {
        val normalized = normalizeUrl(url).ifEmpty { DEFAULT_SYNC_SERVER_URL }
        writeAtomic(configFile, JSONObject().put("serverUrl", normalized).toString(2))
        return normalized
    }

    fun loadSession(): SyncSession? {
        if (!sessionFile.isFile) return null
        return runCatching {
            val obj = JSONObject(sessionFile.readText(Charsets.UTF_8))
            val id = obj.optString("userId").trim()
            val username = obj.optString("username").trim()
            val access = obj.optString("accessToken").trim()
            val refresh = obj.optString("refreshToken").trim()
            if (id.isEmpty() || username.isEmpty() || access.isEmpty() || refresh.isEmpty()) return null
            SyncSession(
                user = SyncUser(id = id, username = username),
                accessToken = access,
                refreshToken = refresh,
                updatedAtMillis = obj.optLong("updatedAt", 0L),
            )
        }.getOrNull()
    }

    fun saveSession(session: SyncSession) {
        val obj = JSONObject()
            .put("userId", session.user.id)
            .put("username", session.user.username)
            .put("accessToken", session.accessToken)
            .put("refreshToken", session.refreshToken)
            .put("updatedAt", session.updatedAtMillis)
        writeAtomic(sessionFile, obj.toString(2))
    }

    fun clearSession() {
        runCatching { sessionFile.delete() }
    }

    fun loadAllLinks(): List<ServerSyncLink> {
        if (!linksFile.isFile) return emptyList()
        return runCatching {
            val arr = JSONArray(linksFile.readText(Charsets.UTF_8))
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val serverId = obj.optString("serverId").trim()
                    val groupId = obj.optString("groupId").trim()
                    if (serverId.isEmpty() || groupId.isEmpty()) continue
                    add(
                        ServerSyncLink(
                            serverId = serverId,
                            groupId = groupId,
                            groupName = obj.optString("groupName", groupId),
                            localWorldRevision = obj.optInt("localWorldRevision", 0),
                            localWorldSha256 = if (obj.isNull("localWorldSha256")) {
                                null
                            } else {
                                obj.optString("localWorldSha256", "").trim().takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
                            },
                            localModManifestRevision = obj.optInt("localModManifestRevision", 0),
                            syncIntervalMinutes = obj.optInt(
                                "syncIntervalMinutes",
                                ServerSyncLink.DEFAULT_SYNC_INTERVAL_MINUTES,
                            ),
                            lastSyncedAtMillis = if (obj.has("lastSyncedAt") && !obj.isNull("lastSyncedAt")) {
                                obj.optLong("lastSyncedAt")
                            } else {
                                null
                            },
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun getLinkForServer(serverId: String): ServerSyncLink? =
        loadAllLinks().firstOrNull { it.serverId == serverId }

    fun getLinkForGroup(groupId: String): ServerSyncLink? =
        loadAllLinks().firstOrNull { it.groupId == groupId }

    fun saveLink(link: ServerSyncLink) {
        val updated = loadAllLinks().filterNot { it.serverId == link.serverId } + link
        writeLinks(updated)
    }

    fun removeLinkForServer(serverId: String) {
        val updated = loadAllLinks().filterNot { it.serverId == serverId }
        writeLinks(updated)
    }

    private fun writeLinks(links: List<ServerSyncLink>) {
        val arr = JSONArray()
        links.forEach { link ->
            val obj = JSONObject()
                .put("serverId", link.serverId)
                .put("groupId", link.groupId)
                .put("groupName", link.groupName)
                .put("localWorldRevision", link.localWorldRevision)
                .put("localWorldSha256", link.localWorldSha256 ?: JSONObject.NULL)
                .put("localModManifestRevision", link.localModManifestRevision)
                .put("syncIntervalMinutes", link.syncIntervalMinutes)
                .put("lastSyncedAt", link.lastSyncedAtMillis ?: JSONObject.NULL)
            arr.put(obj)
        }
        writeAtomic(linksFile, arr.toString(2))
    }

    private fun writeAtomic(target: File, content: String) {
        syncDir.mkdirs()
        val tmp = File(syncDir, "${target.name}.${System.nanoTime()}.tmp")
        try {
            tmp.writeText(content, Charsets.UTF_8)
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        } catch (err: Exception) {
            tmp.delete()
            throw err
        }
    }

    companion object {
        fun normalizeUrl(raw: String): String {
            val trimmed = raw.trim().trimEnd('/')
            if (trimmed.isEmpty()) return ""
            return if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
                trimmed
            } else {
                "https://$trimmed"
            }
        }
    }
}
