package com.tml.pockethoster.runtime

import java.io.File
import java.security.MessageDigest
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

data class WorkshopCacheHit(
    val result: WorkshopQueryResult,
    val fetchedAtMillis: Long,
    val isFresh: Boolean,
)

/**
 * Two-tier (in-memory LRU + bounded JSON disk cache) stale-while-revalidate cache for
 * Steam Workshop queries and full item details.
 *
 * - Fresh hits (< [FRESH_TTL_MS]): returned immediately with zero Steam bridge traffic.
 * - Stale hits (< [STALE_TTL_MS]): displayed immediately on frame 0 while refreshing in the background.
 */
object WorkshopQueryCache {
    const val FRESH_TTL_MS: Long = 5L * 60L * 1000L
    const val STALE_TTL_MS: Long = 24L * 60L * 60L * 1000L
    private const val DETAILS_TTL_MS: Long = 10L * 60L * 1000L
    private const val MAX_MEMORY_QUERIES = 40
    private const val MAX_DISK_FILES = 32
    private const val MAX_DETAILS_ENTRIES = 64
    private const val CACHE_DIR_NAME = "workshop-query-cache"

    private data class MemoryQueryEntry(
        val result: WorkshopQueryResult,
        val fetchedAtMillis: Long,
    )

    private data class MemoryDetailEntry(
        val item: WorkshopItemSummary,
        val fetchedAtMillis: Long,
    )

    private val lock = Any()
    private val memoryQueries = object : LinkedHashMap<String, MemoryQueryEntry>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MemoryQueryEntry>?): Boolean =
            size > MAX_MEMORY_QUERIES
    }
    private val memoryDetails = object : LinkedHashMap<String, MemoryDetailEntry>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MemoryDetailEntry>?): Boolean =
            size > MAX_DETAILS_ENTRIES
    }

    fun queryKey(
        appId: Int,
        category: String?,
        sort: String,
        search: String?,
        page: Int,
    ): String = "$appId|${category.orEmpty().trim()}|${sort.trim()}|${search.orEmpty().trim().lowercase(Locale.US)}|$page"

    fun peekMemory(key: String, nowMillis: Long = System.currentTimeMillis()): WorkshopCacheHit? = synchronized(lock) {
        val entry = memoryQueries[key] ?: return null
        val age = (nowMillis - entry.fetchedAtMillis).coerceAtLeast(0L)
        if (age > STALE_TTL_MS) {
            memoryQueries.remove(key)
            return null
        }
        WorkshopCacheHit(
            result = entry.result,
            fetchedAtMillis = entry.fetchedAtMillis,
            isFresh = age <= FRESH_TTL_MS,
        )
    }

    fun get(
        cacheDir: File?,
        key: String,
        nowMillis: Long = System.currentTimeMillis(),
    ): WorkshopCacheHit? {
        peekMemory(key, nowMillis)?.let { return it }
        val dir = cacheDir?.let { File(it, CACHE_DIR_NAME) } ?: return null
        val file = File(dir, "${sha256Hex(key)}.json")
        if (!file.isFile) return null
        val loaded = runCatching {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val fetchedAt = root.optLong("fetchedAt", 0L)
            val age = (nowMillis - fetchedAt).coerceAtLeast(0L)
            if (fetchedAt <= 0L || age > STALE_TTL_MS) {
                file.delete()
                return null
            }
            val appId = root.optInt("appId", WorkshopBridgeClient.APP_TMODLOADER)
            val total = root.optLong("total", 0L)
            val arr = root.optJSONArray("items") ?: JSONArray()
            val items = List(arr.length()) { idx -> parseItem(arr.getJSONObject(idx)) }
            MemoryQueryEntry(
                result = WorkshopQueryResult(appId = appId, total = total, items = items),
                fetchedAtMillis = fetchedAt,
            )
        }.getOrNull() ?: return null

        synchronized(lock) {
            memoryQueries[key] = loaded
        }
        val age = (nowMillis - loaded.fetchedAtMillis).coerceAtLeast(0L)
        return WorkshopCacheHit(
            result = loaded.result,
            fetchedAtMillis = loaded.fetchedAtMillis,
            isFresh = age <= FRESH_TTL_MS,
        )
    }

    fun put(
        cacheDir: File?,
        key: String,
        result: WorkshopQueryResult,
        nowMillis: Long = System.currentTimeMillis(),
    ) {
        synchronized(lock) {
            memoryQueries[key] = MemoryQueryEntry(result, nowMillis)
        }
        val dir = cacheDir?.let { File(it, CACHE_DIR_NAME) } ?: return
        runCatching {
            dir.mkdirs()
            val arr = JSONArray()
            result.items.forEach { arr.put(serializeItem(it)) }
            val root = JSONObject()
                .put("fetchedAt", nowMillis)
                .put("appId", result.appId)
                .put("total", result.total)
                .put("items", arr)
            val target = File(dir, "${sha256Hex(key)}.json")
            val tmp = File(dir, "${target.name}.tmp")
            tmp.writeText(root.toString(), Charsets.UTF_8)
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            pruneDiskCache(dir)
        }
    }

    fun getDetails(appId: Int, workshopId: String, nowMillis: Long = System.currentTimeMillis()): WorkshopItemSummary? =
        synchronized(lock) {
            val key = "$appId:$workshopId"
            val entry = memoryDetails[key] ?: return null
            if ((nowMillis - entry.fetchedAtMillis).coerceAtLeast(0L) > DETAILS_TTL_MS) {
                memoryDetails.remove(key)
                return null
            }
            entry.item
        }

    fun putDetails(item: WorkshopItemSummary, nowMillis: Long = System.currentTimeMillis()) = synchronized(lock) {
        memoryDetails["${item.appId}:${item.id}"] = MemoryDetailEntry(item, nowMillis)
    }

    fun clearMemoryCache() = synchronized(lock) {
        memoryQueries.clear()
        memoryDetails.clear()
    }

    private fun pruneDiskCache(dir: File) {
        val files = dir.listFiles { f -> f.isFile && f.extension == "json" } ?: return
        if (files.size <= MAX_DISK_FILES) return
        files.sortedBy { it.lastModified() }
            .take(files.size - MAX_DISK_FILES)
            .forEach { it.delete() }
    }

    private fun sha256Hex(raw: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(raw.toByteArray(Charsets.UTF_8))
            .take(16)
            .joinToString("") { "%02x".format(it) }

    private fun serializeItem(item: WorkshopItemSummary): JSONObject = JSONObject()
        .put("appId", item.appId)
        .put("id", item.id)
        .put("internalName", item.internalName)
        .put("title", item.title)
        .put("author", item.author)
        .put("description", item.description)
        .put("fullDescription", item.fullDescription)
        .put("previewUrl", item.previewUrl)
        .put("bannerUrl", item.bannerUrl)
        .put("fileSize", item.fileSizeBytes)
        .put("subscriptions", item.subscriptions)
        .put("votesUp", item.votesUp)
        .put("modSide", item.modSide)
        .put("modReferences", item.modReferences)
        .put("tmlVersions", JSONArray(item.tmlVersions))
        .put("tags", JSONArray(item.tags))
        .put("dependencyIds", JSONArray(item.dependencyIds))
        .put("timeUpdated", item.timeUpdatedSeconds)
        .put("version", item.workshopVersion)

    private fun parseItem(obj: JSONObject): WorkshopItemSummary {
        fun JSONArray?.toStrings(): List<String> =
            if (this == null) emptyList() else List(length()) { optString(it) }.filter { it.isNotBlank() }

        return WorkshopItemSummary(
            appId = obj.optInt("appId", WorkshopBridgeClient.APP_TMODLOADER),
            id = obj.optString("id"),
            internalName = obj.optString("internalName"),
            title = obj.optString("title"),
            author = obj.optString("author"),
            description = obj.optString("description"),
            fullDescription = obj.optString("fullDescription"),
            previewUrl = obj.optString("previewUrl"),
            bannerUrl = obj.optString("bannerUrl"),
            fileSizeBytes = obj.optLong("fileSize", 0L),
            subscriptions = obj.optLong("subscriptions", 0L),
            votesUp = obj.optLong("votesUp", 0L),
            modSide = obj.optString("modSide", "Both"),
            modReferences = obj.optString("modReferences"),
            tmlVersions = obj.optJSONArray("tmlVersions").toStrings(),
            tags = obj.optJSONArray("tags").toStrings(),
            dependencyIds = obj.optJSONArray("dependencyIds").toStrings(),
            timeUpdatedSeconds = obj.optLong("timeUpdated", 0L),
            workshopVersion = obj.optString("version"),
        )
    }
}
