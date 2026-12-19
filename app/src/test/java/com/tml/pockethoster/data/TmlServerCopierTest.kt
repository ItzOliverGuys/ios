package com.tml.pockethoster.data

import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TmlServerCopierTest {
    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var filesDir: File
    private lateinit var template: File
    private val id = "0d6f5a52-2b4e-4d7e-9f00-3c1a6f2b9e11"

    @Before
    fun setUp() {
        filesDir = temp.newFolder("files")
        template = File(filesDir, "software/tmodloader/v2026.10.3.1").apply { mkdirs() }
        File(template, "tModLoader.dll").writeBytes(ByteArray(300_000) { 1 })
        File(template, "tModLoader.runtimeconfig.json").writeText("{}")
        File(template, "Libraries/Native").mkdirs()
        File(template, "Libraries/a.dll").writeBytes(ByteArray(5_000_000) { 2 })
        File(template, "Libraries/Native/b.so").writeBytes(ByteArray(10) { 3 })
        File(template, "Content").mkdirs()
        File(template, "Content/x.xnb").writeText("content")
        File(template, "start-tModLoaderServer.sh").apply { writeText("#!/bin/sh\n"); setExecutable(true) }
        // The release zip ships its own serverconfig.txt: it must never replace the server's.
        File(template, "serverconfig.txt").writeText("from-template")
        File(PrivateServerStorage.profilesDir(filesDir), id).mkdirs()
        File(PrivateServerStorage.serversDir(filesDir), id).mkdirs()
    }

    private fun serverDir() = File(PrivateServerStorage.serversDir(filesDir), id)

    @Test
    fun copiesEverythingIntoTheServerFolderAndKeepsServerItems() {
        File(serverDir(), "serverconfig.txt").writeText("mine")
        File(serverDir(), "SaveData/Worlds").mkdirs()
        File(serverDir(), "SaveData/Worlds/W.wld").writeText("world")
        val copier = TmlServerCopier(filesDir, freeBytes = { Long.MAX_VALUE }, clock = { 42L })
        assertFalse(copier.isCopyPresent(id))
        val progress = mutableListOf<TmlCopyProgress>()
        val marker = copier.copy(id, "v2026.10.3.1", template) { progress += it }

        assertTrue(File(serverDir(), "tModLoader.dll").isFile)
        assertEquals(5_000_000L, File(serverDir(), "Libraries/a.dll").length())
        assertTrue(File(serverDir(), "Libraries/Native/b.so").isFile)
        assertTrue(File(serverDir(), "Content/x.xnb").isFile)
        assertTrue(File(serverDir(), "start-tModLoaderServer.sh").canExecute())
        assertEquals("mine", File(serverDir(), "serverconfig.txt").readText())
        assertEquals("world", File(serverDir(), "SaveData/Worlds/W.wld").readText())

        assertEquals(6, marker.files)
        assertEquals(42L, marker.copiedAtMillis)
        assertFalse("serverconfig.txt" in marker.entries)
        assertTrue(copier.isCopyPresent(id))
        assertNotNull(copier.readMarker(id))
        // The marker lives with the profile, not among the server's files; staging is gone.
        assertFalse(File(serverDir(), TmlServerCopier.MARKER_FILE).exists())
        assertFalse(copier.stagingDir(id).exists())

        // Progress is real: it only grows and ends at the total.
        assertEquals(0L, progress.first().bytesDone)
        progress.zipWithNext().forEach { (a, b) -> assertTrue(b.bytesDone >= a.bytesDone) }
        val last = progress.last()
        assertEquals(last.bytesTotal, last.bytesDone)
        assertEquals(6, last.filesDone)
        assertEquals(100, last.percent)
    }

    @Test
    fun refusesWhenSpaceIsShort() {
        val copier = TmlServerCopier(filesDir, freeBytes = { 1_000_000L })
        try {
            copier.copy(id, "v", template)
            fail("expected NotEnoughSpaceException")
        } catch (e: NotEnoughSpaceException) {
            assertTrue(e.neededBytes > 5_000_000L)
            assertEquals(1_000_000L, e.freeBytes)
        }
        assertFalse(File(serverDir(), "tModLoader.dll").exists())
        assertFalse(copier.isCopyPresent(id))
    }

    @Test
    fun deletedCoreItemMakesTheCopyMissingAndARecopyReplacesLeftovers() {
        val copier = TmlServerCopier(filesDir, freeBytes = { Long.MAX_VALUE })
        copier.copy(id, "v", template)
        assertTrue(copier.isCopyPresent(id))
        File(serverDir(), "Libraries").deleteRecursively()
        assertFalse(copier.isCopyPresent(id))
        // An interrupted earlier copy left a stale file behind: replaced, not merged.
        File(serverDir(), "Content/stale.txt").writeText("old")
        copier.copy(id, "v", template)
        assertTrue(copier.isCopyPresent(id))
        assertFalse(File(serverDir(), "Content/stale.txt").exists())
    }

    @Test
    fun cancelLeavesNoMarkerAndNoStaging() {
        val copier = TmlServerCopier(filesDir, freeBytes = { Long.MAX_VALUE })
        var calls = 0
        try {
            copier.copy(id, "v", template, isCancelled = { ++calls > 3 })
            fail("expected cancel")
        } catch (_: CopyCancelledException) {
        }
        assertFalse(copier.isCopyPresent(id))
        assertFalse(copier.stagingDir(id).exists())
    }

    @Test(expected = IOException::class)
    fun templateWithoutEntryDllIsRefused() {
        File(template, "tModLoader.dll").delete()
        TmlServerCopier(filesDir, freeBytes = { Long.MAX_VALUE }).copy(id, "v", template)
    }

    @Test
    fun coreItemsAreTopLevelOnly() {
        assertTrue(TmlServerCopier.isCoreItem(listOf("tModLoader.dll")))
        assertTrue(TmlServerCopier.isCoreItem(listOf("Libraries")))
        assertTrue(TmlServerCopier.isCoreItem(listOf("Content")))
        assertFalse(TmlServerCopier.isCoreItem(listOf("SaveData", "Content")))
        assertFalse(TmlServerCopier.isCoreItem(listOf("serverconfig.txt")))
        assertFalse(TmlServerCopier.isCoreItem(emptyList()))
    }
}
