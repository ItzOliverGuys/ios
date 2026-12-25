package com.tml.pockethoster.desktop.sync

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import org.json.JSONArray
import org.json.JSONObject

/**
 * Plain-Kotlin HTTP client for `tML-Pocket-Sync` using [HttpURLConnection] + `org.json`.
 * Automatically refreshes expired access tokens once using the stored refresh token.
 */
class SyncApiClient(
    private val store: SyncStore,
    private val connectTimeoutMs: Int = 15_000,
    private val readTimeoutMs: Int = 60_000,
) {
    private val baseUrl: String get() = store.getServerUrl().trimEnd('/')

    fun checkHealth(): Boolean {
        val resp = requestJson("GET", "/health", body = null, auth = false)
        return resp.optBoolean("ok", false)
    }

    fun register(username: String, password: String): SyncSession {
        val resp = requestJson(
            method = "POST",
            path = "/auth/register",
            body = JSONObject().put("username", username.trim()).put("password", password),
            auth = false,
        )
        return parseAndSaveSession(resp)
    }

    fun login(username: String, password: String): SyncSession {
        val resp = requestJson(
            method = "POST",
            path = "/auth/login",
            body = JSONObject().put("username", username.trim()).put("password", password),
            auth = false,
        )
        return parseAndSaveSession(resp)
    }

    fun logout() {
        val session = store.loadSession()
        if (session != null) {
            runCatching {
                requestJson(
                    method = "POST",
                    path = "/auth/logout",
                    body = JSONObject().put("refreshToken", session.refreshToken),
                    auth = false,
                )
            }
        }
        store.clearSession()
    }

    fun listGroups(): List<SyncGroup> {
        val resp = requestJson("GET", "/groups", body = null, auth = true)
        val arr = resp.optJSONArray("groups") ?: JSONArray()
        return List(arr.length()) { i -> parseGroup(arr.getJSONObject(i)) }
    }

    fun createGroup(
        name: String,
        software: String = "tmodloader",
        softwareVersion: String? = null,
        worldName: String? = null,
    ): SyncGroup {
        val payload = JSONObject()
            .put("name", name.trim())
            .put("software", software)
        softwareVersion?.takeIf { it.isNotBlank() }?.let { payload.put("softwareVersion", it) }
        worldName?.takeIf { it.isNotBlank() }?.let { payload.put("worldName", it) }
        val resp = requestJson("POST", "/groups", body = payload, auth = true)
        return parseGroup(resp.getJSONObject("group"))
    }

    fun joinGroup(inviteCode: String): SyncGroup {
        val resp = requestJson(
            method = "POST",
            path = "/groups/join",
            body = JSONObject().put("inviteCode", inviteCode.trim()),
            auth = true,
        )
        return parseGroup(resp.getJSONObject("group"))
    }

    fun getGroup(groupId: String): SyncGroup {
        val resp = requestJson("GET", "/groups/${enc(groupId)}", body = null, auth = true)
        return parseGroup(resp.getJSONObject("group"))
    }

    fun rotateInvite(groupId: String): String {
        val resp = requestJson("POST", "/groups/${enc(groupId)}/invite/rotate", body = JSONObject(), auth = true)
        return resp.getString("inviteCode")
    }

    fun leaveGroup(groupId: String) {
        requestJson("POST", "/groups/${enc(groupId)}/leave", body = JSONObject(), auth = true)
    }

    fun deleteGroup(groupId: String) {
        requestJson("DELETE", "/groups/${enc(groupId)}", body = null, auth = true)
    }

    fun removeMember(groupId: String, userId: String) {
        requestJson("DELETE", "/groups/${enc(groupId)}/members/${enc(userId)}", body = null, auth = true)
    }

    fun claimHost(groupId: String, address: String? = null): SyncLeaseClaim {
        val body = JSONObject().apply {
            if (!address.isNullOrBlank()) put("address", address)
        }
        val resp = requestJson("POST", "/groups/${enc(groupId)}/host/claim", body = body, auth = true)
        return SyncLeaseClaim(
            leaseToken = resp.getString("leaseToken"),
            leaseExpiresAtMillis = resp.getLong("leaseExpiresAt"),
            leaseTtlSeconds = resp.optInt("leaseTtlSeconds", 180),
            host = parseHost(resp.optJSONObject("host")),
            worldRevision = resp.optInt("worldRevision", 0),
            worldSha256 = resp.optNullableString("worldSha256"),
            modManifestRevision = resp.optInt("modManifestRevision", 0),
        )
    }

    fun heartbeatHost(groupId: String, leaseToken: String, address: String? = null) {
        val body = if (address != null) JSONObject().put("address", address) else JSONObject()
        requestJson(
            method = "POST",
            path = "/groups/${enc(groupId)}/host/heartbeat",
            body = body,
            auth = true,
            extraHeaders = mapOf("X-Host-Lease" to leaseToken),
        )
    }

    fun releaseHost(groupId: String, leaseToken: String) {
        requestJson(
            method = "POST",
            path = "/groups/${enc(groupId)}/host/release",
            body = JSONObject(),
            auth = true,
            extraHeaders = mapOf("X-Host-Lease" to leaseToken),
        )
    }

    fun keepAliveWorld(groupId: String) {
        requestJson("POST", "/groups/${enc(groupId)}/world/keep-alive", body = JSONObject(), auth = true)
    }

    fun uploadWorld(
        groupId: String,
        leaseToken: String,
        bundle: PackedWorldBundle,
        baseRevision: Int,
        worldName: String?,
    ): SyncWorldUploadResult = withAuthRetry { accessToken ->
        val conn = openConnection("PUT", "/groups/${enc(groupId)}/world", transferTimeout = true)
        conn.doOutput = true
        conn.setFixedLengthStreamingMode(bundle.sizeBytes)
        conn.setRequestProperty("Authorization", "Bearer $accessToken")
        conn.setRequestProperty("X-Host-Lease", leaseToken)
        conn.setRequestProperty("X-World-Sha256", bundle.sha256)
        conn.setRequestProperty("X-Base-Revision", baseRevision.toString())
        conn.setRequestProperty("Content-Type", "application/zip")
        if (!worldName.isNullOrBlank()) {
            conn.setRequestProperty("X-World-Name", worldName)
        }
        try {
            FileInputStream(bundle.zipFile).use { input ->
                conn.outputStream.use { out ->
                    input.copyTo(out, bufferSize = 64 * 1024)
                }
            }
            val code = conn.responseCode
            val text = readBody(conn, code)
            if (code !in 200..299) throw parseError(code, text, conn)
            val json = JSONObject(text)
            SyncWorldUploadResult(
                unchanged = json.optBoolean("unchanged", false),
                revision = json.optInt("revision", baseRevision),
                sha256 = json.optString("sha256", bundle.sha256),
                sizeBytes = json.optLong("sizeBytes", bundle.sizeBytes),
            )
        } finally {
            conn.disconnect()
        }
    }

    fun downloadWorld(
        groupId: String,
        destFile: File,
        ifNoneMatchSha256: String? = null,
    ): SyncWorldDownloadResult = withAuthRetry { accessToken ->
        val conn = openConnection("GET", "/groups/${enc(groupId)}/world", transferTimeout = true)
        conn.setRequestProperty("Authorization", "Bearer $accessToken")
        if (!ifNoneMatchSha256.isNullOrBlank()) {
            conn.setRequestProperty("If-None-Match", "\"$ifNoneMatchSha256\"")
        }
        try {
            val code = conn.responseCode
            val revision = conn.getHeaderField("X-World-Revision")?.toIntOrNull() ?: 0
            val sha256 = conn.getHeaderField("X-World-Sha256")?.trim()?.ifEmpty { null }
            if (code == 304) {
                return@withAuthRetry SyncWorldDownloadResult(
                    notModified = true,
                    revision = revision,
                    sha256 = sha256 ?: ifNoneMatchSha256,
                    sizeBytes = 0L,
                )
            }
            if (code !in 200..299) {
                throw parseError(code, readBody(conn, code), conn)
            }
            destFile.parentFile?.mkdirs()
            val tmp = File(destFile.parentFile, "${destFile.name}.dl.tmp")
            try {
                conn.inputStream.use { input ->
                    FileOutputStream(tmp).use { out ->
                        input.copyTo(out, bufferSize = 64 * 1024)
                    }
                }
                if (!tmp.renameTo(destFile)) {
                    tmp.copyTo(destFile, overwrite = true)
                    tmp.delete()
                }
            } catch (err: Exception) {
                tmp.delete()
                throw err
            }
            SyncWorldDownloadResult(
                notModified = false,
                revision = revision,
                sha256 = sha256,
                sizeBytes = destFile.length(),
            )
        } finally {
            conn.disconnect()
        }
    }

    fun getMods(groupId: String): SyncModManifestResponse {
        val resp = requestJson("GET", "/groups/${enc(groupId)}/mods", body = null, auth = true)
        return SyncModManifestResponse(
            revision = resp.optInt("revision", 0),
            software = resp.optNullableString("software") ?: "tmodloader",
            softwareVersion = resp.optNullableString("softwareVersion"),
            manifest = parseManifest(resp.optJSONObject("manifest")),
        )
    }

    fun putMods(
        groupId: String,
        manifest: SyncModManifest,
        software: String? = null,
        softwareVersion: String? = null,
        leaseToken: String? = null,
    ): SyncModManifestResponse {
        val manifestJson = JSONObject()
            .put("enabled", JSONArray(manifest.enabled))
            .put("workshopIds", JSONArray(manifest.workshopIds))
            .put(
                "customMods",
                JSONArray().apply {
                    manifest.customMods.forEach { m ->
                        put(
                            JSONObject()
                                .put("name", m.name)
                                .put("sha256", m.sha256)
                                .put("sizeBytes", m.sizeBytes),
                        )
                    }
                },
            )
        val payload = JSONObject().put("manifest", manifestJson)
        software?.let { payload.put("software", it) }
        softwareVersion?.let { payload.put("softwareVersion", it) }
        val headers = if (!leaseToken.isNullOrBlank()) mapOf("X-Host-Lease" to leaseToken) else emptyMap()
        val resp = requestJson(
            method = "PUT",
            path = "/groups/${enc(groupId)}/mods",
            body = payload,
            auth = true,
            extraHeaders = headers,
        )
        return SyncModManifestResponse(
            revision = resp.optInt("revision", 0),
            software = resp.optNullableString("software") ?: "tmodloader",
            softwareVersion = resp.optNullableString("softwareVersion"),
            manifest = parseManifest(resp.optJSONObject("manifest")),
        )
    }

    fun uploadCustomMod(
        groupId: String,
        file: File,
        sha256: String,
        leaseToken: String? = null,
    ): Boolean = withAuthRetry { accessToken ->
        val conn = openConnection("PUT", "/groups/${enc(groupId)}/mods/custom/${enc(sha256)}", transferTimeout = true)
        conn.doOutput = true
        conn.setFixedLengthStreamingMode(file.length())
        conn.setRequestProperty("Authorization", "Bearer $accessToken")
        conn.setRequestProperty("X-Filename", file.name)
        conn.setRequestProperty("Content-Type", "application/octet-stream")
        if (!leaseToken.isNullOrBlank()) conn.setRequestProperty("X-Host-Lease", leaseToken)
        try {
            FileInputStream(file).use { input ->
                conn.outputStream.use { out -> input.copyTo(out, bufferSize = 64 * 1024) }
            }
            val code = conn.responseCode
            val text = readBody(conn, code)
            if (code !in 200..299) throw parseError(code, text, conn)
            !JSONObject(text).optBoolean("deduplicated", false)
        } finally {
            conn.disconnect()
        }
    }

    fun downloadCustomMod(groupId: String, sha256: String, destFile: File) = withAuthRetry { accessToken ->
        val conn = openConnection("GET", "/groups/${enc(groupId)}/mods/custom/${enc(sha256)}", transferTimeout = true)
        conn.setRequestProperty("Authorization", "Bearer $accessToken")
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw parseError(code, readBody(conn, code), conn)
            destFile.parentFile?.mkdirs()
            val tmp = File(destFile.parentFile, "${destFile.name}.dl.tmp")
            try {
                conn.inputStream.use { input ->
                    FileOutputStream(tmp).use { out -> input.copyTo(out, bufferSize = 64 * 1024) }
                }
                if (!tmp.renameTo(destFile)) {
                    tmp.copyTo(destFile, overwrite = true)
                    tmp.delete()
                }
            } catch (err: Exception) {
                tmp.delete()
                throw err
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun refreshSession(refreshToken: String): SyncSession {
        val resp = requestJson(
            method = "POST",
            path = "/auth/refresh",
            body = JSONObject().put("refreshToken", refreshToken),
            auth = false,
        )
        return parseAndSaveSession(resp)
    }

    private fun <T> withAuthRetry(block: (accessToken: String) -> T): T {
        val session = store.loadSession() ?: throw SyncApiException(401, "Not signed in to Cloud Sync")
        return try {
            block(session.accessToken)
        } catch (err: SyncApiException) {
            if (err.statusCode != 401) throw err
            val refreshed = try {
                refreshSession(session.refreshToken)
            } catch (refreshErr: Exception) {
                store.clearSession()
                throw SyncApiException(401, "Session expired; please sign in again")
            }
            block(refreshed.accessToken)
        }
    }

    private fun requestJson(
        method: String,
        path: String,
        body: JSONObject?,
        auth: Boolean,
        extraHeaders: Map<String, String> = emptyMap(),
    ): JSONObject {
        val execute: (String?) -> JSONObject = { token ->
            val conn = openConnection(method, path)
            if (token != null) conn.setRequestProperty("Authorization", "Bearer $token")
            extraHeaders.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            try {
                if (body != null) {
                    val bytes = body.toString().toByteArray(Charsets.UTF_8)
                    conn.doOutput = true
                    conn.setRequestProperty("Content-Type", "application/json")
                    conn.setFixedLengthStreamingMode(bytes.size)
                    conn.outputStream.use { it.write(bytes) }
                }
                val code = conn.responseCode
                val text = readBody(conn, code)
                if (code !in 200..299) throw parseError(code, text, conn)
                if (text.isBlank()) JSONObject() else JSONObject(text)
            } finally {
                conn.disconnect()
            }
        }
        return if (auth) withAuthRetry(execute) else execute(null)
    }

    private fun openConnection(method: String, path: String, transferTimeout: Boolean = false): HttpURLConnection {
        val conn = (URL("$baseUrl$path").openConnection() as HttpURLConnection)
        conn.requestMethod = method
        conn.connectTimeout = connectTimeoutMs
        conn.readTimeout = if (transferTimeout) TRANSFER_TIMEOUT_MS else readTimeoutMs
        conn.setRequestProperty("Accept", "application/json")
        conn.setRequestProperty("User-Agent", "tML-Pocket-Hoster/sync")
        return conn
    }

    companion object {
        private const val TRANSFER_TIMEOUT_MS = 180_000
    }

    private fun readBody(conn: HttpURLConnection, code: Int): String {
        val stream = if (code in 200..399) conn.inputStream else conn.errorStream
        return stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
    }

    private fun parseError(code: Int, body: String, conn: HttpURLConnection): SyncApiException {
        val json = runCatching { JSONObject(body) }.getOrNull()
        val msg = json?.optString("error")?.takeIf { it.isNotBlank() } ?: "Sync server error (HTTP $code)"
        val host = json?.optJSONObject("host")?.let(::parseHost)
        val retryAfter = conn.getHeaderField("Retry-After")?.toIntOrNull()
            ?: json?.optInt("retryAfterSeconds", -1)?.takeIf { it > 0 }
        val currentRev = if (json != null && json.has("currentRevision")) json.optInt("currentRevision") else null
        return SyncApiException(
            statusCode = code,
            message = msg,
            conflictHost = host,
            retryAfterSeconds = retryAfter,
            currentRevision = currentRev,
        )
    }

    private fun parseAndSaveSession(resp: JSONObject): SyncSession {
        val userObj = resp.getJSONObject("user")
        val session = SyncSession(
            user = SyncUser(id = userObj.getString("id"), username = userObj.getString("username")),
            accessToken = resp.getString("accessToken"),
            refreshToken = resp.getString("refreshToken"),
            updatedAtMillis = System.currentTimeMillis(),
        )
        store.saveSession(session)
        return session
    }

    private fun parseHost(obj: JSONObject?): SyncHostStatus {
        if (obj == null || !obj.optBoolean("active", false)) return SyncHostStatus(active = false)
        return SyncHostStatus(
            active = true,
            userId = obj.optNullableString("userId"),
            username = obj.optNullableString("username"),
            address = obj.optNullableString("address"),
            startedAtMillis = obj.optLong("startedAt", 0L).takeIf { it > 0L },
            leaseExpiresAtMillis = obj.optLong("leaseExpiresAt", 0L).takeIf { it > 0L },
        )
    }

    private fun parseWorld(obj: JSONObject?): SyncWorldInfo {
        if (obj == null) {
            return SyncWorldInfo(null, 0, null, 0L, null, null, null, null)
        }
        val warnObj = obj.optJSONObject("expiryWarning")
        val warning = if (warnObj != null) {
            SyncExpiryWarning(
                expiresAtMillis = warnObj.optLong("expiresAt", 0L),
                daysRemaining = warnObj.optInt("daysRemaining", 1),
                message = warnObj.optString("message", "World backup expiring soon"),
            )
        } else {
            null
        }
        return SyncWorldInfo(
            name = obj.optNullableString("name"),
            revision = obj.optInt("revision", 0),
            sha256 = obj.optNullableString("sha256"),
            sizeBytes = obj.optLong("sizeBytes", 0L),
            updatedAtMillis = if (obj.has("updatedAt") && !obj.isNull("updatedAt")) obj.optLong("updatedAt") else null,
            updatedBy = obj.optNullableString("updatedBy"),
            expiresAtMillis = if (obj.has("expiresAt") && !obj.isNull("expiresAt")) obj.optLong("expiresAt") else null,
            expiryWarning = warning,
        )
    }

    private fun parseManifest(obj: JSONObject?): SyncModManifest {
        if (obj == null) return SyncModManifest()
        val enabledArr = obj.optJSONArray("enabled") ?: JSONArray()
        val workshopArr = obj.optJSONArray("workshopIds") ?: JSONArray()
        val customArr = obj.optJSONArray("customMods") ?: JSONArray()
        return SyncModManifest(
            enabled = List(enabledArr.length()) { enabledArr.getString(it) },
            workshopIds = List(workshopArr.length()) { workshopArr.getString(it) },
            customMods = List(customArr.length()) { i ->
                val c = customArr.getJSONObject(i)
                SyncCustomMod(
                    name = c.getString("name"),
                    sha256 = c.getString("sha256"),
                    sizeBytes = c.getLong("sizeBytes"),
                )
            },
        )
    }

    private fun parseGroup(obj: JSONObject): SyncGroup {
        val membersArr = obj.optJSONArray("members")
        val members = if (membersArr != null) {
            List(membersArr.length()) { i ->
                val m = membersArr.getJSONObject(i)
                SyncGroupMember(
                    id = m.getString("id"),
                    username = m.getString("username"),
                    role = m.optString("role", "member"),
                    joinedAtMillis = m.optLong("joinedAt", 0L),
                )
            }
        } else {
            emptyList()
        }
        return SyncGroup(
            id = obj.getString("id"),
            name = obj.getString("name"),
            role = obj.optString("role", "member"),
            ownerId = obj.optString("ownerId"),
            inviteCode = obj.optString("inviteCode"),
            software = obj.optNullableString("software") ?: "tmodloader",
            softwareVersion = obj.optNullableString("softwareVersion"),
            world = parseWorld(obj.optJSONObject("world")),
            modManifestRevision = obj.optInt("modManifestRevision", 0),
            host = parseHost(obj.optJSONObject("host")),
            createdAtMillis = obj.optLong("createdAt", 0L),
            members = members,
            modManifest = obj.optJSONObject("modManifest")?.let(::parseManifest),
        )
    }

    /**
     * Android's `org.json.JSONObject.optString(key)` returns the literal string `"null"` when a
     * JSON field is explicitly `null`. Always check [JSONObject.isNull] first.
     */
    private fun JSONObject.optNullableString(key: String): String? {
        if (isNull(key)) return null
        val v = optString(key, "").trim()
        return if (v.isEmpty() || v.equals("null", ignoreCase = true)) null else v
    }

    private fun enc(segment: String): String = URLEncoder.encode(segment, "UTF-8")
}
