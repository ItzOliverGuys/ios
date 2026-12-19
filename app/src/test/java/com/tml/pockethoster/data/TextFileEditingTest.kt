package com.tml.pockethoster.data

import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.UUID
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Reading and atomically saving files from the in-app text editor. */
class TextFileEditingTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private open class ForwardingStore(private val delegate: SharedDocumentStore) : SharedDocumentStore by delegate

    /** Fails every write after [failAfterBytes] bytes, like a full disk. */
    private class FailingWriteStore(delegate: SharedDocumentStore, private val failAfterBytes: Int) :
        ForwardingStore(delegate) {
        override fun openOutputStream(documentId: String): OutputStream {
            val real = super.openOutputStream(documentId)
            return object : OutputStream() {
                var written = 0
                override fun write(b: Int) {
                    if (written >= failAfterBytes) throw IOException("No space left on device")
                    written++
                    real.write(b)
                }
                override fun write(b: ByteArray, off: Int, len: Int) {
                    for (i in off until off + len) write(b[i].toInt())
                }
                override fun close() = real.close()
            }
        }
    }

    /** A store without an atomic replace, like a generic document provider. */
    private class NoAtomicReplaceStore(private val delegate: SharedDocumentStore) : SharedDocumentStore {
        override fun findChild(parentId: String, name: String) = delegate.findChild(parentId, name)
        override fun createDirectory(parentId: String, name: String) = delegate.createDirectory(parentId, name)
        override fun createFile(parentId: String, name: String) = delegate.createFile(parentId, name)
        override fun listChildren(parentId: String) = delegate.listChildren(parentId)
        override fun openInputStream(documentId: String) = delegate.openInputStream(documentId)
        override fun openOutputStream(documentId: String) = delegate.openOutputStream(documentId)
        override fun renameDocument(documentId: String, parentId: String, newName: String) =
            delegate.renameDocument(documentId, parentId, newName)
        override fun moveDocument(documentId: String, sourceParentId: String, targetParentId: String) =
            delegate.moveDocument(documentId, sourceParentId, targetParentId)
        override fun deleteDocument(documentId: String) = delegate.deleteDocument(documentId)
    }

    private class Fixture(val root: File, val serverId: String, val files: ServerFiles) {
        fun file(relative: String) = File(root, "servers/$serverId/$relative")
        fun write(relative: String, bytes: ByteArray) {
            val target = file(relative)
            target.parentFile?.mkdirs()
            target.writeBytes(bytes)
        }
        fun write(relative: String, text: String) = write(relative, text.toByteArray())
        fun folderNames(relative: String = "") = file(relative).list()!!.sorted()
    }

    private fun prepare(wrap: (SharedDocumentStore) -> SharedDocumentStore = { it }): Fixture {
        val root = tempFolder.newFolder("shared").canonicalFile
        val serverId = UUID.randomUUID().toString()
        val repository = SharedStorageRepository(wrap(DirectFileDocumentStore(root)), root.absolutePath)
        repository.ensureBaseDirectories()
        repository.ensureServerDirectory(serverId)
        return Fixture(root, serverId, ServerFiles(repository, serverId))
    }

    @Test
    fun readsUtf8TextFile() {
        val f = prepare()
        f.write("serverconfig.txt", "maxplayers=8\nport=7777\n")
        val read = f.files.readText(listOf("serverconfig.txt"))
        read as TextFileRead.Loaded
        assertEquals("maxplayers=8\nport=7777\n", read.text)
        assertEquals(23L, read.sizeBytes)
    }

    @Test
    fun refusesFilesOverTheLimitWithoutDecoding() {
        val f = prepare()
        f.write("big.log", ByteArray((TextFiles.MAX_EDITABLE_BYTES + 1).toInt()) { 'a'.code.toByte() })
        val read = f.files.readText(listOf("big.log"))
        assertEquals(TextFileRead.TooLarge(TextFiles.MAX_EDITABLE_BYTES + 1, TextFiles.MAX_EDITABLE_BYTES), read)
        f.write("small.txt", "0123456789")
        assertTrue(f.files.readText(listOf("small.txt"), maxBytes = 9) is TextFileRead.TooLarge)
        assertTrue(f.files.readText(listOf("small.txt"), maxBytes = 10) is TextFileRead.Loaded)
    }

    @Test
    fun refusesNonUtf8() {
        val f = prepare()
        f.write("latin1.txt", byteArrayOf('c'.code.toByte(), 0xE9.toByte()))
        f.write("Mod.dll", byteArrayOf('M'.code.toByte(), 'Z'.code.toByte(), 0x90.toByte(), 0))
        assertEquals(TextFileRead.NotText, f.files.readText(listOf("latin1.txt")))
        assertEquals(TextFileRead.NotText, f.files.readText(listOf("Mod.dll")))
    }

    @Test
    fun saveReplacesContentsAndLeavesNoTempFile() {
        val f = prepare()
        f.write("Config/server.cfg", "a=1\r\nb=2\r\n")
        val read = f.files.readText(listOf("Config", "server.cfg")) as TextFileRead.Loaded
        val saved = f.files.writeText(listOf("Config", "server.cfg"), read.text + "c=3\n", read.format)
        assertEquals("a=1\r\nb=2\r\nc=3\r\n", f.file("Config/server.cfg").readText())
        assertEquals("server.cfg", saved.name)
        assertEquals(15L, saved.sizeBytes)
        assertEquals(listOf("server.cfg"), f.folderNames("Config"))
    }

    @Test
    fun saveCanShrinkAFile() {
        val f = prepare()
        f.write("notes.md", "a long line of text that will be shortened\n")
        f.files.writeText(listOf("notes.md"), "short\n", TextFormat())
        assertEquals("short\n", f.file("notes.md").readText())
    }

    @Test
    fun failedSaveKeepsTheOriginalAndRemovesTheTempFile() {
        val f = prepare { FailingWriteStore(it, failAfterBytes = 4) }
        f.write("serverconfig.txt", "original\n")
        assertThrows(IOException::class.java) {
            f.files.writeText(listOf("serverconfig.txt"), "a much longer replacement\n", TextFormat())
        }
        assertEquals("original\n", f.file("serverconfig.txt").readText())
        assertEquals(listOf("serverconfig.txt"), f.folderNames())
    }

    @Test
    fun saveWorksOnStoresWithoutAtomicReplace() {
        val f = prepare { NoAtomicReplaceStore(it) }
        f.write("enabled.json", "[\"OldMod\"]")
        f.files.writeText(listOf("enabled.json"), "[]", TextFormat())
        assertEquals("[]", f.file("enabled.json").readText())
        assertEquals(listOf("enabled.json"), f.folderNames())
    }

    @Test
    fun existingTempNameIsNotOverwritten() {
        val f = prepare()
        f.write("a.txt", "old")
        f.write(".a.txt.tmp", "someone else's file")
        f.files.writeText(listOf("a.txt"), "new", TextFormat())
        assertEquals("new", f.file("a.txt").readText())
        assertEquals("someone else's file", f.file(".a.txt.tmp").readText())
        assertEquals(listOf(".a.txt.tmp", "a.txt"), f.folderNames())
    }

    @Test
    fun savingIsConfinedToTheServerFolder() {
        val f = prepare()
        f.write("a.txt", "x")
        assertThrows(IllegalArgumentException::class.java) {
            f.files.writeText(listOf("..", "a.txt"), "y", TextFormat())
        }
        assertThrows(IllegalArgumentException::class.java) {
            f.files.writeText(emptyList(), "y", TextFormat())
        }
        assertThrows(IllegalArgumentException::class.java) {
            f.files.readText(listOf("..", "..", "secret.txt"))
        }
        assertThrows(IOException::class.java) {
            f.files.writeText(listOf("missing.txt"), "y", TextFormat())
        }
        assertFalse(f.file("missing.txt").exists())
        File(f.root, "servers/${f.serverId}/folder").mkdirs()
        assertThrows(IOException::class.java) {
            f.files.writeText(listOf("folder"), "y", TextFormat())
        }
    }

    @Test
    fun savedBytesRoundTrip() {
        val f = prepare()
        val bytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "ü=1\n".toByteArray()
        f.write("x.ini", bytes)
        val read = f.files.readText(listOf("x.ini")) as TextFileRead.Loaded
        f.files.writeText(listOf("x.ini"), read.text, read.format)
        assertArrayEquals(bytes, f.file("x.ini").readBytes())
    }
}
