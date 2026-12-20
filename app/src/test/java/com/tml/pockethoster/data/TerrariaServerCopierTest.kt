package com.tml.pockethoster.data

import com.tml.pockethoster.domain.ServerSoftware
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TerrariaServerCopierTest {
    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var filesDir: File
    private lateinit var template: File
    private val id = "7a1c2e3f-4b5d-4e6f-8a9b-0c1d2e3f4a5b"

    @Before
    fun setUp() {
        filesDir = temp.newFolder("files")
        template = File(filesDir, "software/terraria/1.4.6.2").apply { mkdirs() }
        File(template, "TerrariaServer.exe").writeBytes(ByteArray(400_000) { 1 })
        File(template, "FNA.dll").writeBytes(ByteArray(50_000) { 2 })
        File(template, "FNA.dll.config").writeText("<configuration/>")
        File(template, "OpenNAT.dll").writeBytes(ByteArray(1_000) { 3 })
        File(PrivateServerStorage.profilesDir(filesDir), id).mkdirs()
        File(PrivateServerStorage.serversDir(filesDir), id).mkdirs()
    }

    private fun serverDir() = File(PrivateServerStorage.serversDir(filesDir), id)

    @Test
    fun copiesTheServerFilesAndKeepsWorlds() {
        File(serverDir(), "SaveData/Worlds").mkdirs()
        File(serverDir(), "SaveData/Worlds/W.wld").writeText("world")
        val copier = TmlServerCopier(filesDir, freeBytes = { Long.MAX_VALUE }, spec = ServerCopySpec.TERRARIA)
        assertFalse(copier.isCopyPresent(id))
        val marker = copier.copy(id, "1.4.6.2", template)
        assertEquals(listOf("FNA.dll", "FNA.dll.config", "OpenNAT.dll", "TerrariaServer.exe"), marker.entries)
        assertEquals(4, marker.files)
        assertTrue(copier.isCopyPresent(id))
        assertEquals(400_000L, File(serverDir(), "TerrariaServer.exe").length())
        assertEquals("world", File(serverDir(), "SaveData/Worlds/W.wld").readText())
        // Its own marker, next to (never instead of) a tModLoader one.
        assertTrue(File(File(PrivateServerStorage.profilesDir(filesDir), id), "terraria-copy.properties").isFile)
        assertFalse(TmlServerCopier(filesDir).isCopyPresent(id))
        assertTrue(TmlServerCopier.forSoftware(filesDir, ServerSoftware.TERRARIA).isCopyPresent(id))
        // Nothing appears in the server folder that the user did not see before, except the files.
        assertEquals(setOf("SaveData", "FNA.dll", "FNA.dll.config", "OpenNAT.dll", "TerrariaServer.exe"), serverDir().list()!!.toSet())
    }

    @Test
    fun deletingTheExeMakesTheCopyMissing() {
        val copier = TmlServerCopier(filesDir, freeBytes = { Long.MAX_VALUE }, spec = ServerCopySpec.TERRARIA)
        copier.copy(id, "1.4.6.2", template)
        File(serverDir(), "TerrariaServer.exe").delete()
        assertFalse(copier.isCopyPresent(id))
        File(template, "TerrariaServer.exe").copyTo(File(serverDir(), "TerrariaServer.exe"))
        File(serverDir(), "FNA.dll").delete()
        assertFalse(copier.isCopyPresent(id))
    }

    @Test
    fun coreItemsIncludeTheTerrariaFiles() {
        assertTrue(TmlServerCopier.isCoreItem(listOf("TerrariaServer.exe")))
        assertTrue(TmlServerCopier.isCoreItem(listOf("FNA.dll")))
        assertFalse(TmlServerCopier.isCoreItem(listOf("FNA.dll.config")))
    }
}
