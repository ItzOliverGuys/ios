package com.tml.pockethoster.install

import java.io.IOException
import kotlin.random.Random
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DownloaderTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val server = TestServer()
    private val payload = Random(7).nextBytes(300_000)
    private val noSleep: (Long) -> Unit = {}

    @After
    fun tearDown() = server.close()

    private fun downloader(attempts: Int = 4) = Downloader(UrlConnectionHttpClient(), sleeper = noSleep, maxAttempts = attempts)

    @Test
    fun downloadsWholeFileAndReportsProgress() {
        val url = server.put("/file.bin", payload)
        val part = temp.newFolder().resolve("job.part")
        val progress = mutableListOf<DownloadProgress>()
        val result = downloader().download(url, part, payload.size.toLong(), DownloadState(null, null, null), { null }) { progress += it }
        assertArrayEquals(payload, part.readBytes())
        assertEquals(payload.size.toLong(), result.downloadedBytes)
        assertEquals(payload.size.toLong(), result.totalBytes)
        assertEquals(true, result.rangeSupported)
        assertTrue(progress.isNotEmpty())
        assertEquals(payload.size.toLong(), progress.last().downloadedBytes)
        assertTrue(progress.zipWithNext().all { (a, b) -> b.downloadedBytes >= a.downloadedBytes })
    }

    @Test
    fun followsRedirects() {
        server.put("/real.bin", payload)
        val part = temp.newFolder().resolve("job.part")
        downloader().download(server.url("/redirect/real.bin"), part, null, DownloadState(null, null, null), { null }) {}
        assertArrayEquals(payload, part.readBytes())
    }

    @Test
    fun resumesInterruptedDownloadWithRange() {
        val url = server.put("/file.bin", TestServer.Resource(payload, cutAfter = 100_000, cutTimes = 1))
        val part = temp.newFolder().resolve("job.part")
        downloader().download(url, part, payload.size.toLong(), DownloadState(null, null, null), { null }) {}
        assertArrayEquals(payload, part.readBytes())
        // First request had no range; the retry resumed from where the file stopped.
        assertEquals(null, server.rangeHeaders.first())
        val resumed = server.rangeHeaders.last()!!
        val offset = resumed.removePrefix("bytes=").removeSuffix("-").toLong()
        assertTrue("resumed at $offset", offset in 1..100_000)
    }

    @Test
    fun resumesExistingPartFileAfterRestart() {
        val url = server.put("/file.bin", payload)
        val part = temp.newFolder().resolve("job.part")
        part.writeBytes(payload.copyOfRange(0, 120_000))
        val result = downloader().download(url, part, payload.size.toLong(), DownloadState(payload.size.toLong(), "\"v1\"", true), { null }) {}
        assertArrayEquals(payload, part.readBytes())
        assertEquals("bytes=120000-", server.rangeHeaders.single())
        assertEquals(true, result.rangeSupported)
    }

    @Test
    fun restartsFromZeroWhenServerIgnoresRange() {
        val url = server.put("/file.bin", TestServer.Resource(payload, supportsRange = false))
        val part = temp.newFolder().resolve("job.part")
        part.writeBytes(payload.copyOfRange(0, 50_000))
        val result = downloader().download(url, part, payload.size.toLong(), DownloadState(null, null, null), { null }) {}
        assertArrayEquals(payload, part.readBytes())
        assertEquals(false, result.rangeSupported)
    }

    @Test
    fun pauseStopsDownloadAndKeepsPartFile() {
        val url = server.put("/file.bin", payload)
        val part = temp.newFolder().resolve("job.part")
        var stop: StopRequest? = null
        try {
            Downloader(UrlConnectionHttpClient(), sleeper = noSleep, clock = { System.nanoTime() / 1_000_000 }).download(
                url, part, payload.size.toLong(), DownloadState(null, null, null), { stop },
            ) { stop = StopRequest.PAUSE }
            fail("expected pause")
        } catch (e: JobStoppedException) {
            assertEquals(StopRequest.PAUSE, e.request)
            assertTrue(part.exists())
        }
    }

    @Test
    fun stopRequestedBeforeStartThrows() {
        val url = server.put("/file.bin", payload)
        val part = temp.newFolder().resolve("job.part")
        try {
            downloader().download(url, part, null, DownloadState(null, null, null), { StopRequest.CANCEL }) {}
            fail("expected stop")
        } catch (e: JobStoppedException) {
            assertEquals(StopRequest.CANCEL, e.request)
        }
        assertEquals(0, server.requestCount.get())
    }

    @Test
    fun notFoundFailsWithoutRetrying() {
        val part = temp.newFolder().resolve("job.part")
        try {
            downloader().download(server.url("/missing"), part, null, DownloadState(null, null, null), { null }) {}
            fail("expected failure")
        } catch (e: HttpStatusException) {
            assertEquals(404, e.status)
        }
        assertEquals(1, server.requestCount.get())
    }

    @Test
    fun publishedSizeMismatchFails() {
        val url = server.put("/file.bin", payload)
        val part = temp.newFolder().resolve("job.part")
        try {
            downloader().download(url, part, 10L, DownloadState(null, null, null), { null }) {}
            fail("expected failure")
        } catch (e: SizeMismatchException) {
            assertTrue(e.message!!.contains("published size"))
        }
    }

    @Test
    fun givesUpAfterRepeatedCuts() {
        val url = server.put("/file.bin", TestServer.Resource(payload, supportsRange = false, cutAfter = 1_000, cutTimes = 10))
        val part = temp.newFolder().resolve("job.part")
        try {
            downloader(attempts = 3).download(url, part, payload.size.toLong(), DownloadState(null, null, null), { null }) {}
            fail("expected failure")
        } catch (e: IOException) {
            assertFalse(e is JobStoppedException)
        }
        assertEquals(3, server.requestCount.get())
    }

    @Test
    fun parsesContentRange() {
        assertEquals(ContentRange(10, 99, 100), ContentRange.parse("bytes 10-99/100"))
        assertEquals(ContentRange(0, 5, null), ContentRange.parse("bytes 0-5/*"))
        assertEquals(null, ContentRange.parse("bytes */100"))
    }

    @Test
    fun speedMeterUsesSlidingWindow() {
        val meter = SpeedMeter(windowMillis = 1_000)
        meter.record(0, 0)
        assertEquals(1000L, meter.record(1_000, 1_000))
        assertEquals(1000L, meter.record(2_000, 2_000))
    }
}
