package com.tml.pockethoster.install

import java.io.File
import java.io.FileOutputStream
import java.io.IOException

enum class StopRequest { PAUSE, CANCEL, TIMEOUT }

/** Thrown out of a phase when the user paused or cancelled, or Android stopped the service. */
class JobStoppedException(val request: StopRequest) : IOException("Stopped: $request")

fun interface JobControl {
    fun stopRequest(): StopRequest?

    fun throwIfStopped() {
        stopRequest()?.let { throw JobStoppedException(it) }
    }
}

data class DownloadState(
    val totalBytes: Long?,
    val etag: String?,
    val rangeSupported: Boolean?,
)

data class DownloadProgress(
    val downloadedBytes: Long,
    val totalBytes: Long?,
    val bytesPerSecond: Long,
    val rangeSupported: Boolean?,
    val etag: String?,
)

/** Bytes per second over a short sliding window. */
class SpeedMeter(private val windowMillis: Long = 3_000) {
    private val samples = ArrayDeque<Pair<Long, Long>>()

    fun record(nowMillis: Long, totalBytes: Long): Long {
        samples.addLast(nowMillis to totalBytes)
        while (samples.size > 2 && nowMillis - samples.first().first > windowMillis) samples.removeFirst()
        val (t0, b0) = samples.first()
        val dt = nowMillis - t0
        return if (dt <= 0) 0 else ((totalBytes - b0) * 1000 / dt).coerceAtLeast(0)
    }
}

/**
 * Downloads into a `.part` file, resuming it with an HTTP Range request when the server
 * supports ranges (checked on every response, never assumed) and starting over when it does
 * not. Transient network errors are retried with backoff from where the file left off.
 */
class Downloader(
    private val http: HttpClient,
    private val clock: () -> Long = System::currentTimeMillis,
    private val sleeper: (Long) -> Unit = { Thread.sleep(it) },
    private val maxAttempts: Int = 4,
    private val retryDelayMillis: Long = 2_000,
) {
    fun download(
        url: String,
        part: File,
        expectedSize: Long?,
        initial: DownloadState,
        control: JobControl,
        onProgress: (DownloadProgress) -> Unit,
    ): DownloadProgress {
        val state = initial
        var attempt = 0
        while (true) {
            control.throwIfStopped()
            try {
                return attemptOnce(url, part, expectedSize, state, control, onProgress)
            } catch (e: JobStoppedException) {
                throw e
            } catch (e: HttpStatusException) {
                if (e.status != 408 && e.status != 429 && e.status < 500) throw e
                attempt++
                if (attempt >= maxAttempts) throw e
            } catch (e: SizeMismatchException) {
                throw e
            } catch (e: IOException) {
                attempt++
                if (attempt >= maxAttempts) throw e
            }
            sleeper(retryDelayMillis * (1L shl (attempt - 1)))
        }
    }

    private fun attemptOnce(
        url: String,
        part: File,
        expectedSize: Long?,
        state: DownloadState,
        control: JobControl,
        onProgress: (DownloadProgress) -> Unit,
    ): DownloadProgress {
        part.parentFile?.mkdirs()
        val existing = if (part.isFile) part.length() else 0L
        val knownTotal = state.totalBytes ?: expectedSize
        if (existing > 0 && knownTotal != null && existing == knownTotal) {
            return DownloadProgress(existing, knownTotal, 0, state.rangeSupported, state.etag)
        }
        if (knownTotal != null && existing > knownTotal) part.delete()
        val offset = if (part.isFile) part.length() else 0L
        val headers = buildMap {
            if (offset > 0) {
                put("Range", "bytes=$offset-")
                state.etag?.takeIf { !it.startsWith("W/") }?.let { put("If-Range", it) }
            }
        }
        http.open(url, headers).use { response ->
            var rangeSupported = state.rangeSupported
            val etag = response.header("etag") ?: state.etag
            val append: Boolean
            val total: Long?
            when (response.status) {
                206 -> {
                    val range = ContentRange.parse(response.header("content-range"))
                        ?: throw IOException("Server sent a partial response without a valid range")
                    if (range.start != offset) {
                        part.delete()
                        throw IOException("Server resumed at the wrong offset")
                    }
                    rangeSupported = true
                    append = true
                    total = range.total ?: response.header("content-length")?.toLongOrNull()?.plus(offset)
                }
                200 -> {
                    if (offset > 0) rangeSupported = false
                    if (rangeSupported == null && response.header("accept-ranges").equals("bytes", ignoreCase = true)) {
                        rangeSupported = true
                    }
                    append = false
                    total = response.header("content-length")?.toLongOrNull()
                }
                416 -> {
                    // The requested start is at or past the end: the file is either complete or
                    // stale. Start over; the checksum decides what is complete.
                    part.delete()
                    throw IOException("Server rejected the resume position; restarting")
                }
                else -> throw HttpStatusException(response.status, url)
            }
            if (expectedSize != null && total != null && total != expectedSize) {
                throw SizeMismatchException("Download size $total does not match the published size $expectedSize")
            }
            var downloaded = if (append) offset else 0L
            val meter = SpeedMeter()
            meter.record(clock(), downloaded)
            var lastReport = 0L
            FileOutputStream(part, append).use { out ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    control.throwIfStopped()
                    val read = response.body.read(buffer)
                    if (read < 0) break
                    out.write(buffer, 0, read)
                    downloaded += read
                    val now = clock()
                    val speed = meter.record(now, downloaded)
                    if (now - lastReport >= PROGRESS_INTERVAL_MS) {
                        lastReport = now
                        onProgress(DownloadProgress(downloaded, total, speed, rangeSupported, etag))
                    }
                }
                out.fd.sync()
            }
            if (total != null && downloaded != total) {
                throw IOException("Connection closed after $downloaded of $total bytes")
            }
            val done = DownloadProgress(downloaded, total ?: downloaded, 0, rangeSupported, etag)
            onProgress(done)
            return done
        }
    }

    private companion object {
        const val PROGRESS_INTERVAL_MS = 250L
    }
}

class SizeMismatchException(message: String) : IOException(message)

internal data class ContentRange(val start: Long, val end: Long, val total: Long?) {
    companion object {
        private val PATTERN = Regex("""bytes\s+(\d+)-(\d+)/(\d+|\*)""", RegexOption.IGNORE_CASE)

        fun parse(value: String?): ContentRange? {
            val m = PATTERN.matchEntire(value?.trim() ?: return null) ?: return null
            return ContentRange(m.groupValues[1].toLong(), m.groupValues[2].toLong(), m.groupValues[3].toLongOrNull())
        }
    }
}
