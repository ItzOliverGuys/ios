package com.tml.pockethoster.data

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WorldSnapshotStoreTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun takesRollingSnapshotsAndRestoresWorldAndTwld() {
        val worldsDir = tempFolder.newFolder("Worlds")
        val snapsDir = tempFolder.newFolder("Snapshots")
        val store = WorldSnapshotStore(snapsDir)

        // Missing world returns null safely
        assertNull(store.takeSnapshot(worldsDir, "Missing"))

        val wld = File(worldsDir, "CalamityWorld.wld").apply { writeText("world-v1") }
        val twld = File(worldsDir, "CalamityWorld.twld").apply { writeText("moddata-v1") }

        val snap1 = store.takeSnapshot(worldsDir, "CalamityWorld", reason = "Pre-start", nowMillis = 1_700_000_000_000L, maxSnapshots = 2)!!
        assertTrue(snap1.includesTwld)

        // Overwrite world and take two more snapshots to verify rolling retention (max 2)
        wld.writeText("world-v2")
        twld.writeText("moddata-v2")
        val snap2 = store.takeSnapshot(worldsDir, "CalamityWorld", reason = "Manual", nowMillis = 1_700_000_060_000L, maxSnapshots = 2)!!

        wld.writeText("world-corrupted")
        twld.writeText("moddata-corrupted")
        val snap3 = store.takeSnapshot(worldsDir, "CalamityWorld", reason = "Console", nowMillis = 1_700_000_120_000L, maxSnapshots = 2)!!

        val listed = store.listSnapshots()
        assertEquals(listOf(snap3.id, snap2.id), listed.map { it.id })

        // Restore snap2 -> recovers world-v2 & moddata-v2
        val restoredFiles = store.restoreSnapshot(snap2.id, worldsDir)
        assertEquals(setOf("CalamityWorld.wld", "CalamityWorld.twld"), restoredFiles.toSet())
        assertEquals("world-v2", wld.readText())
        assertEquals("moddata-v2", twld.readText())
    }

    @Test
    fun restoreBlocksUnsafeArchiveEntries() {
        val worldsDir = tempFolder.newFolder("WorldsUnsafe")
        val snapsDir = tempFolder.newFolder("SnapsUnsafe")
        val store = WorldSnapshotStore(snapsDir)
        val badZip = store.archiveFile("evil")
        ZipOutputStream(FileOutputStream(badZip)).use { zos ->
            zos.putNextEntry(ZipEntry("../escape.wld"))
            zos.write("bad".toByteArray())
            zos.closeEntry()
        }
        try {
            store.restoreSnapshot("evil", worldsDir)
            fail("Expected unsafe snapshot entry to be blocked")
        } catch (expected: IOException) {
            assertTrue(expected.message.orEmpty().contains("unsafe path", ignoreCase = true))
        }
    }
}
