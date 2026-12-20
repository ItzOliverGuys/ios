package com.tml.pockethoster.runtime

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WorkshopQueryCacheTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @After
    fun tearDown() {
        WorkshopQueryCache.clearMemoryCache()
    }

    private fun sampleItem(id: String, title: String) = WorkshopItemSummary(
        appId = WorkshopBridgeClient.APP_TMODLOADER,
        id = id,
        internalName = title.replace(" ", ""),
        title = title,
        author = "Tester",
        description = "Short desc",
        fullDescription = "Full desc",
        previewUrl = "https://images.steamusercontent.com/ugc/$id/thumb.jpg",
        bannerUrl = "https://images.steamusercontent.com/ugc/$id/banner.jpg",
        fileSizeBytes = 123_456L,
        subscriptions = 50_000L,
        votesUp = 1_200L,
        modSide = "Both",
        modReferences = "",
        tmlVersions = listOf("1.4.4"),
        tags = listOf("1.4.4", "Utilities"),
        dependencyIds = listOf("999999"),
    )

    @Test
    fun cachesInMemoryAndPersistsToDiskWithFreshAndStaleStates() {
        val cacheDir = tempFolder.newFolder("cache")
        val key = WorkshopQueryCache.queryKey(1281930, null, "popular", null, 1)
        val result = WorkshopQueryResult(
            appId = 1281930,
            total = 42_000L,
            items = listOf(sampleItem("2824688072", "Calamity Mod")),
        )
        val t0 = 1_700_000_000_000L
        WorkshopQueryCache.put(cacheDir, key, result, nowMillis = t0)

        // Fresh in-memory hit
        val memHit = WorkshopQueryCache.get(cacheDir, key, nowMillis = t0 + 60_000L)
        assertNotNull(memHit)
        assertTrue(memHit!!.isFresh)
        assertEquals("Calamity Mod", memHit.result.items.single().title)
        assertEquals(42_000L, memHit.result.total)

        // Clear memory cache -> still loads from disk after restart
        WorkshopQueryCache.clearMemoryCache()
        val diskFresh = WorkshopQueryCache.get(cacheDir, key, nowMillis = t0 + 120_000L)
        assertNotNull(diskFresh)
        assertTrue(diskFresh!!.isFresh)
        assertEquals(listOf("999999"), diskFresh.result.items.single().dependencyIds)

        // After FRESH_TTL_MS -> returns stale hit for immediate UI display + background refresh
        val staleHit = WorkshopQueryCache.get(
            cacheDir,
            key,
            nowMillis = t0 + WorkshopQueryCache.FRESH_TTL_MS + 60_000L,
        )
        assertNotNull(staleHit)
        assertFalse(staleHit!!.isFresh)

        // After STALE_TTL_MS -> expires cleanly
        val expired = WorkshopQueryCache.get(
            cacheDir,
            key,
            nowMillis = t0 + WorkshopQueryCache.STALE_TTL_MS + 1_000L,
        )
        assertNull(expired)
    }

    @Test
    fun cachesFullItemDetailsInMemory() {
        val item = sampleItem("1234567", "Magic Storage")
        val t0 = 1_700_000_000_000L
        WorkshopQueryCache.putDetails(item, nowMillis = t0)
        assertEquals("Magic Storage", WorkshopQueryCache.getDetails(1281930, "1234567", nowMillis = t0 + 5_000L)?.title)
        assertNull(WorkshopQueryCache.getDetails(1281930, "1234567", nowMillis = t0 + 20L * 60L * 1000L))
    }
}
