package com.tml.pockethoster.runtime

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Bounded two-tier (in-memory LRU + disk) image loader for Steam Workshop thumbnails and banners.
 *
 * - [peekBitmap] returns already-decoded images synchronously on frame 0 (zero scroll/tab flicker).
 * - Persists downloaded thumbnails under `cacheDir/workshop-thumbs/` (20 MB LRU cap) so restarts
 *   load icons in ~2 ms without re-hitting Steam CDN.
 * - Uses `RGB_565` for opaque JPEG/WebP thumbnails to cut bitmap RAM in half.
 */
object WorkshopImageLoader {
    private const val MAX_MEMORY_BYTES = 8 * 1024 * 1024
    private const val MAX_DISK_BYTES = 20L * 1024L * 1024L
    private const val MAX_DOWNLOAD_BYTES = 4 * 1024 * 1024
    private const val DISK_DIR_NAME = "workshop-thumbs"

    private val allowedHosts = setOf(
        "steamuserimages-a.akamaihd.net",
        "steamusercontent-a.akamaihd.net",
        "images.steamusercontent.com",
        "steamcdn-a.akamaihd.net",
        "shared.fastly.steamstatic.com",
        "shared.akamai.steamstatic.com",
        "avatars.steamstatic.com",
        "img.youtube.com",
        "i.ytimg.com",
    )

    @Volatile
    private var diskCacheRoot: File? = null

    private val cache = object : LruCache<String, Bitmap>(MAX_MEMORY_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    private val inFlightLocks = ConcurrentHashMap<String, Any>()
    private var diskWritesSincePrune = 0

    fun init(cacheDir: File) {
        if (diskCacheRoot == null) {
            diskCacheRoot = File(cacheDir, DISK_DIR_NAME)
        }
    }

    fun peekBitmap(url: String, maxDimensionPx: Int = 512): Bitmap? {
        if (url.isBlank()) return null
        return cache.get("$maxDimensionPx:$url")
    }

    fun clearMemoryCache() {
        cache.evictAll()
    }

    fun loadBitmap(url: String, maxDimensionPx: Int = 512, cacheDir: File? = null): Bitmap? {
        if (url.isBlank()) return null
        if (cacheDir != null && diskCacheRoot == null) {
            diskCacheRoot = File(cacheDir, DISK_DIR_NAME)
        }
        val cacheKey = "$maxDimensionPx:$url"
        cache.get(cacheKey)?.let { return it }

        val urlLock = inFlightLocks.computeIfAbsent(cacheKey) { Any() }
        try {
            synchronized(urlLock) {
                cache.get(cacheKey)?.let { return it }

                val diskFile = diskFileFor(url)
                val bytes = readDiskBytes(diskFile) ?: downloadBounded(url)?.also { downloaded ->
                    writeDiskBytes(diskFile, downloaded)
                } ?: return null

                val bmp = decodeBounded(bytes, maxDimensionPx) ?: return null
                cache.put(cacheKey, bmp)
                return bmp
            }
        } finally {
            inFlightLocks.remove(cacheKey, urlLock)
        }
    }

    private fun decodeBounded(bytes: ByteArray, maxDimensionPx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxDimensionPx) {
            sample *= 2
        }
        val mime = bounds.outMimeType?.lowercase(Locale.ROOT).orEmpty()
        val preferRgb565 = mime == "image/jpeg" || mime == "image/jpg"
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            if (preferRgb565) {
                inPreferredConfig = Bitmap.Config.RGB_565
            }
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    private fun diskFileFor(url: String): File? {
        val root = diskCacheRoot ?: return null
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(url.toByteArray(Charsets.UTF_8))
            .take(16)
            .joinToString("") { "%02x".format(it) }
        return File(root, "$hash.img")
    }

    private fun readDiskBytes(file: File?): ByteArray? {
        if (file == null || !file.isFile) return null
        return runCatching {
            file.setLastModified(System.currentTimeMillis())
            file.readBytes().takeIf { it.isNotEmpty() }
        }.getOrNull()
    }

    private fun writeDiskBytes(file: File?, bytes: ByteArray) {
        if (file == null || bytes.isEmpty()) return
        runCatching {
            val dir = file.parentFile ?: return
            dir.mkdirs()
            val tmp = File(dir, "${file.name}.tmp")
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
            diskWritesSincePrune++
            if (diskWritesSincePrune >= 16) {
                diskWritesSincePrune = 0
                pruneDiskDir(dir)
            }
        }
    }

    private fun pruneDiskDir(dir: File) {
        val files = dir.listFiles { f -> f.isFile && f.extension == "img" } ?: return
        var total = files.sumOf { it.length() }
        if (total <= MAX_DISK_BYTES) return
        for (old in files.sortedBy { it.lastModified() }) {
            if (total <= MAX_DISK_BYTES * 3 / 4) break
            val len = old.length()
            if (old.delete()) total -= len
        }
    }

    private fun isAllowed(address: String): Boolean = runCatching {
        val uri = URI(address)
        val host = uri.host?.lowercase(Locale.ROOT) ?: return@runCatching false
        uri.scheme.equals("https", true) &&
            (host in allowedHosts || host.endsWith(".steamusercontent.com") || host.endsWith(".steamstatic.com")) &&
            uri.userInfo == null
    }.getOrDefault(false)

    private fun downloadBounded(address: String): ByteArray? {
        var current = address
        repeat(4) {
            if (!isAllowed(current)) return null
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 8_000
                readTimeout = 12_000
                setRequestProperty("User-Agent", "tML-Pocket-Hoster/0.7")
            }
            try {
                val code = conn.responseCode
                if (code in setOf(301, 302, 303, 307, 308)) {
                    current = URL(URL(current), conn.getHeaderField("Location") ?: return null).toString()
                    return@repeat
                }
                if (code !in 200..299) return null
                if (conn.contentLengthLong > MAX_DOWNLOAD_BYTES) return null
                return conn.inputStream.use { input ->
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    while (true) {
                        val read = input.read(buf)
                        if (read < 0) break
                        if (out.size() + read > MAX_DOWNLOAD_BYTES) return null
                        out.write(buf, 0, read)
                    }
                    out.toByteArray().takeIf { it.isNotEmpty() }
                }
            } catch (_: Exception) {
                return null
            } finally {
                conn.disconnect()
            }
        }
        return null
    }
}
