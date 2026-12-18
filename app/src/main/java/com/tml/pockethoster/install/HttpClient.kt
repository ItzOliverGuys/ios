package com.tml.pockethoster.install

import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

class HttpStatusException(val status: Int, url: String) : IOException("HTTP $status from ${hostOf(url)}")

internal fun hostOf(url: String): String = runCatching { URL(url).host }.getOrDefault("server")

class HttpResponse(
    val status: Int,
    val headers: Map<String, String>,
    val body: InputStream,
    private val onClose: () -> Unit,
) : AutoCloseable {
    fun header(name: String): String? = headers[name.lowercase()]

    override fun close() {
        runCatching { body.close() }
        onClose()
    }
}

/** The small slice of HTTP the installer needs; tests run it against a local server. */
interface HttpClient {
    /** Performs a GET (or HEAD) following redirects and keeping request headers on each hop. */
    fun open(url: String, headers: Map<String, String> = emptyMap(), method: String = "GET"): HttpResponse

    fun getText(url: String, headers: Map<String, String> = emptyMap()): String =
        open(url, headers).use { response ->
            if (response.status !in 200..299) throw HttpStatusException(response.status, url)
            response.body.readBytes().toString(Charsets.UTF_8)
        }

    /** Content length from a HEAD request, or null if the server does not say. */
    fun contentLength(url: String): Long? = runCatching {
        open(url, method = "HEAD").use { response ->
            if (response.status !in 200..299) null else response.header("content-length")?.toLongOrNull()
        }
    }.getOrNull()
}

class UrlConnectionHttpClient(
    private val userAgent: String = "tML-Pocket-Hoster (Android installer)",
    private val connectTimeoutMs: Int = 20_000,
    private val readTimeoutMs: Int = 30_000,
) : HttpClient {
    override fun open(url: String, headers: Map<String, String>, method: String): HttpResponse {
        var current = url
        repeat(MAX_REDIRECTS + 1) {
            val connection = (URL(current).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                requestMethod = method
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                setRequestProperty("User-Agent", userAgent)
                setRequestProperty("Accept-Encoding", "identity")
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            val status = connection.responseCode
            if (status in 300..399 && status != 304) {
                val location = connection.getHeaderField("Location")
                connection.disconnect()
                if (location.isNullOrBlank()) throw IOException("Redirect without a location")
                val next = URL(URL(current), location)
                if (next.protocol != "https" && URL(current).protocol == "https") {
                    throw IOException("Refusing redirect from HTTPS to ${next.protocol}")
                }
                current = next.toString()
                return@repeat
            }
            val responseHeaders = connection.headerFields
                .filterKeys { it != null }
                .mapKeys { it.key.lowercase() }
                .mapValues { it.value.lastOrNull().orEmpty() }
            val stream = if (status >= 400) connection.errorStream ?: java.io.ByteArrayInputStream(ByteArray(0)) else connection.inputStream
            return HttpResponse(status, responseHeaders, stream) { connection.disconnect() }
        }
        throw IOException("Too many redirects")
    }

    private companion object {
        const val MAX_REDIRECTS = 6
    }
}
