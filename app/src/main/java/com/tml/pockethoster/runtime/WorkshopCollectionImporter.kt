package com.tml.pockethoster.runtime

import android.content.Context
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import org.json.JSONObject

data class WorkshopCollectionEntry(
    val summary: WorkshopItemSummary,
    val alreadyInstalled: Boolean,
    val isClientOnly: Boolean,
) {
    val selectedByDefault: Boolean
        get() = !alreadyInstalled && !isClientOnly
}

data class WorkshopCollectionPreview(
    val collectionId: String,
    val entries: List<WorkshopCollectionEntry>,
)

data class WorkshopCollectionInstallResult(
    val installedCount: Int,
    val dependenciesInstalled: Int,
    val failed: List<String>,
)

/**
 * Fetches and batch-installs Steam Workshop Collections for tModLoader using Steam's public
 * `ISteamRemoteStorage/GetCollectionDetails/v1/` endpoint + the local `:workshop` bridge.
 */
object WorkshopCollectionImporter {
    private const val COLLECTION_API_URL =
        "https://api.steampowered.com/ISteamRemoteStorage/GetCollectionDetails/v1/"
    private const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 12_000
    private const val BATCH_CHUNK_SIZE = 50

    private val PURE_DIGITS_REGEX = Regex("""^\d{5,15}$""")
    private val QUERY_ID_REGEX = Regex("""[?&]id=(\d{5,15})""")
    private val STEAM_URI_REGEX = Regex("""CommunityFilePage/(\d{5,15})""", RegexOption.IGNORE_CASE)

    /** Extracts a Steam Workshop Collection ID from a numeric ID, HTTPS URL, or `steam://` link. */
    fun extractCollectionId(rawInput: String): String? {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return null
        if (PURE_DIGITS_REGEX.matches(trimmed)) return trimmed
        QUERY_ID_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.let { return it }
        STEAM_URI_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.let { return it }
        return null
    }

    /** Parses child Workshop item IDs from a `GetCollectionDetails/v1/` JSON response. */
    fun parseCollectionChildIds(json: String): List<String> {
        val root = JSONObject(json)
        val response = root.optJSONObject("response") ?: return emptyList()
        val collections = response.optJSONArray("collectiondetails") ?: return emptyList()
        if (collections.length() == 0) return emptyList()
        val first = collections.optJSONObject(0) ?: return emptyList()
        val children = first.optJSONArray("children") ?: return emptyList()
        val out = LinkedHashSet<String>()
        for (i in 0 until children.length()) {
            val child = children.optJSONObject(i) ?: continue
            val id = child.optString("publishedfileid").trim()
            if (PURE_DIGITS_REGEX.matches(id)) {
                out.add(id)
            }
        }
        return out.toList()
    }

    /** Calls Steam's public `GetCollectionDetails/v1/` HTTPS endpoint to retrieve child item IDs. */
    fun fetchCollectionChildIds(collectionId: String): List<String> {
        require(PURE_DIGITS_REGEX.matches(collectionId)) { "Invalid Steam Workshop Collection ID" }
        val body = "collectioncount=1&publishedfileids[0]=${URLEncoder.encode(collectionId, "UTF-8")}"
        val conn = (URL(COLLECTION_API_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = false
            doOutput = true
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            setRequestProperty("User-Agent", "tML-Pocket-Hoster/1.0")
        }
        try {
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IOException("Steam Collection API returned HTTP $code")
            }
            val bytes = ByteArrayOutputStream()
            conn.inputStream.use { input ->
                val buf = ByteArray(8192)
                var total = 0
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_RESPONSE_BYTES) {
                        throw IOException("Steam Collection response exceeded size limit")
                    }
                    bytes.write(buf, 0, read)
                }
            }
            return parseCollectionChildIds(bytes.toString(Charsets.UTF_8.name()))
        } finally {
            conn.disconnect()
        }
    }

    /** Resolves a collection URL/ID into previewable Workshop entries with client-only & installed flags. */
    fun previewCollection(
        context: Context,
        rawInput: String,
        installedWorkshopIds: Set<String>,
        installedModIdsLower: Set<String>,
    ): WorkshopCollectionPreview {
        val collectionId = extractCollectionId(rawInput)
            ?: throw IOException("Enter a valid Steam Workshop Collection ID or link.")
        val childIds = fetchCollectionChildIds(collectionId)
        if (childIds.isEmpty()) {
            throw IOException("No items found in collection #$collectionId. Make sure it is a public Steam Collection.")
        }
        val detailsById = LinkedHashMap<String, WorkshopItemSummary>()
        childIds.chunked(BATCH_CHUNK_SIZE).forEach { chunk ->
            val fetched = WorkshopBridgeClient.getBatchDetails(
                context = context,
                appId = WorkshopBridgeClient.APP_TMODLOADER,
                workshopIds = chunk,
            )
            fetched.forEach { detailsById[it.id] = it }
        }
        val entries = childIds.mapNotNull { id ->
            val summary = detailsById[id] ?: return@mapNotNull null
            val already = summary.id in installedWorkshopIds ||
                (summary.internalName.isNotBlank() && summary.internalName.lowercase() in installedModIdsLower)
            val clientOnly = summary.modSide.equals("Client", ignoreCase = true)
            WorkshopCollectionEntry(
                summary = summary,
                alreadyInstalled = already,
                isClientOnly = clientOnly,
            )
        }
        if (entries.isEmpty()) {
            throw IOException("Could not load item details for collection #$collectionId.")
        }
        return WorkshopCollectionPreview(collectionId = collectionId, entries = entries)
    }

    /** Downloads and installs selected collection mods (plus their missing Workshop dependencies). */
    fun installSelectedItems(
        context: Context,
        items: List<WorkshopItemSummary>,
        serverId: String?,
        installedWorkshopIds: Set<String>,
        onProgress: (String) -> Unit,
    ): WorkshopCollectionInstallResult {
        val queue = LinkedHashMap<String, Pair<String, Boolean>>() // workshopId -> (label, isDependency)
        val selectedIds = items.map { it.id }.toSet()
        items.forEach { item ->
            item.dependencyIds.forEach { depId ->
                if (depId !in selectedIds && depId !in installedWorkshopIds && depId !in queue) {
                    queue[depId] = "Dependency #$depId" to true
                }
            }
            queue[item.id] = item.title.ifBlank { "#${item.id}" } to false
        }

        var installedCount = 0
        var depCount = 0
        val failed = mutableListOf<String>()
        val total = queue.size

        queue.entries.forEachIndexed { idx, (wid, meta) ->
            val (label, isDep) = meta
            val prefix = "[${idx + 1}/$total] "
            try {
                onProgress("${prefix}Downloading $label…")
                val dl = WorkshopBridgeClient.download(
                    context = context,
                    appId = WorkshopBridgeClient.APP_TMODLOADER,
                    workshopId = wid,
                ) { msg, _ -> onProgress("$prefix$label: $msg") }
                WorkshopContentInstaller.installForServer(
                    context = context,
                    filesDir = context.filesDir,
                    serverId = serverId,
                    download = dl,
                    isPlugin = false,
                    autoEnable = serverId != null,
                )
                if (isDep) depCount++ else installedCount++
            } catch (err: Throwable) {
                failed.add("$label: ${err.message ?: err.javaClass.simpleName}")
            }
        }
        return WorkshopCollectionInstallResult(
            installedCount = installedCount,
            dependenciesInstalled = depCount,
            failed = failed,
        )
    }
}
