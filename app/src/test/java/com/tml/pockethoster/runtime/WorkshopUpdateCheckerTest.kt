package com.tml.pockethoster.runtime

import com.tml.pockethoster.data.InstalledModItem
import com.tml.pockethoster.data.ServerModMemoryState
import com.tml.pockethoster.data.WorkshopModRecord
import com.tml.pockethoster.domain.ModSide
import com.tml.pockethoster.domain.TmodMetadata
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WorkshopUpdateCheckerTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun installedMod(
        id: String,
        version: String,
        loaderVersion: String,
        workshopId: String?,
        mtime: Long,
    ): InstalledModItem {
        val file = File(tempFolder.root, "$id.tmod").apply {
            writeText("dummy")
            setLastModified(mtime)
        }
        return InstalledModItem(
            id = id,
            fileName = file.name,
            file = file,
            metadata = TmodMetadata(
                name = id,
                version = version,
                loaderVersion = loaderVersion,
                title = id,
                author = "Author",
                description = "",
                dependencies = emptyList(),
                side = ModSide.BOTH,
                sizeBytes = 5L,
            ),
            parseError = null,
            enabled = true,
            sizeBytes = 5L,
            dependencies = emptyList(),
            enabledDependents = emptyList(),
            workshopId = workshopId,
        )
    }

    private fun remoteSummary(id: String, version: String, timeUpdatedSec: Long) = WorkshopItemSummary(
        appId = WorkshopBridgeClient.APP_TMODLOADER,
        id = id,
        internalName = "Mod$id",
        title = "Mod $id",
        author = "Author",
        description = "",
        fullDescription = "",
        previewUrl = "",
        bannerUrl = "",
        fileSizeBytes = 100L,
        subscriptions = 1000L,
        votesUp = 10L,
        modSide = "Both",
        modReferences = "",
        tmlVersions = listOf("1.4.4"),
        tags = emptyList(),
        dependencyIds = emptyList(),
        timeUpdatedSeconds = timeUpdatedSec,
        workshopVersion = version,
    )

    @Test
    fun detectsVersionAndTimestampUpdatesAndFlagsLegacyLoaderVersions() {
        val t0 = 1_700_000_000_000L
        val calamity = installedMod("CalamityMod", version = "2.0.3", loaderVersion = "2026.10.3.1", workshopId = "2824688072", mtime = t0)
        val upToDate = installedMod("MagicStorage", version = "0.7.0", loaderVersion = "2026.10.3.1", workshopId = "2563309347", mtime = t0)
        val legacy = installedMod("OldMod", version = "1.0.0", loaderVersion = "2022.9.47.0", workshopId = null, mtime = t0)

        assertFalse(calamity.metadata!!.isLegacyLoaderVersion)
        assertTrue(legacy.metadata!!.isLegacyLoaderVersion)

        val mem = ServerModMemoryState(
            workshopRecords = mapOf(
                "CalamityMod" to WorkshopModRecord("CalamityMod", "2824688072", 1281930, "CalamityMod", "2.0.3", false, t0),
                "MagicStorage" to WorkshopModRecord("MagicStorage", "2563309347", 1281930, "MagicStorage", "0.7.0", false, t0),
            ),
        )
        val remote = mapOf(
            "2824688072" to remoteSummary("2824688072", version = "2.0.4", timeUpdatedSec = (t0 / 1000L) + 3600L),
            "2563309347" to remoteSummary("2563309347", version = "0.7.0", timeUpdatedSec = (t0 / 1000L)),
        )

        val updates = WorkshopUpdateChecker.findAvailableUpdates(listOf(calamity, upToDate, legacy), mem, remote)
        assertEquals(1, updates.size)
        assertEquals("CalamityMod", updates.single().modId)
        assertEquals("2.0.4", updates.single().latestVersion)
    }
}
