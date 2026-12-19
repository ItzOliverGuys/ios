package com.tml.pockethoster.runtime

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.Locale

/**
 * Safe bounded HTTP image loader + in-memory LRU cache for Steam Workshop thumbnails and banners.
 */
object WorkshopImageLoader {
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

    private val cache = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun loadBitmap(url: String, maxDimensionPx: Int = 512): Bitmap? {
        if (url.isBlank()) return null
        val cacheKey = "$maxDimensionPx:$url"
        cache.get(cacheKey)?.let { return it }

        val bytes = downloadBounded(url) ?: return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxDimensionPx) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
        cache.put(cacheKey, bmp)
        return bmp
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
                setRequestProperty("User-Agent", "tML-Pocket-Hoster/0.4")
            }
            try {
                val code = conn.responseCode
                if (code in setOf(301, 302, 303, 307, 308)) {
                    current = URL(URL(current), conn.getHeaderField("Location") ?: return null).toString()
                    return@repeat
                }
                if (code !in 200..299) return null
                if (conn.contentLengthLong > MAX_BYTES) return null
                return conn.inputStream.use { input ->
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    while (true) {
                        val read = input.read(buf)
                        if (read < 0) break
                        if (out.size() + read > MAX_BYTES) return null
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

    private const val MAX_BYTES = 4 * 1024 * 1024
}
