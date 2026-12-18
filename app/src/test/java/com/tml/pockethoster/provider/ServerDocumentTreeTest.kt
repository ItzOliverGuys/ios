package com.tml.pockethoster.provider

import com.tml.pockethoster.data.PrivateServerStorage
import com.tml.pockethoster.data.ServerFiles
import com.tml.pockethoster.data.ServerRepository
import com.tml.pockethoster.domain.ServerDraft
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.domain.WorldDifficulty
import com.tml.pockethoster.domain.WorldSize
import java.io.File
import java.io.FileNotFoundException
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The document provider's core: IDs, confinement, rows and every file operation. */
class ServerDocumentTreeTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var filesDir: File
    private lateinit var serversDir: File
    private lateinit var profiles: ServerRepository
    private lateinit var tree: ServerDocumentTree
    private lateinit var serverId: String
    private lateinit var serverDocId: String

    private fun draft(name: String) = ServerDraft(
        name = name,
        software = ServerSoftware.TMODLOADER,
        worldName = "World",
        worldSize = WorldSize.SMALL,
        difficulty = WorldDifficulty.NORMAL,
        seed = "",
        maxPlayers = 8,
        port = 7777,
    )

    @Before
    fun setUp() {
        filesDir = tempFolder.newFolder("files").canonicalFile
        serversDir = PrivateServerStorage.serversDir(filesDir)
        profiles = ServerRepository(filesDir)
        serverId = profiles.createServer(draft("Survival")).id
        serverDocId = "servers/$serverId"
        tree = ServerDocumentTree(serversDir, serverName = { id -> profiles.loadServer(id)?.name })
    }

    private fun serverFile(path: String) = File(serversDir, "$serverId/$path")

    private fun assertNotFound(block: () -> Unit) {
        assertThrows(FileNotFoundException::class.java) { block() }
    }

    // --- Root and listing --------------------------------------------------------------------

    @Test
    fun rootIdTitleAndDocumentAreStable() {
        assertEquals("tml-pocket-hoster-servers", ServerDocumentTree.ROOT_ID)
        assertEquals("tML Pocket Hoster — Servers", ServerDocumentTree.ROOT_TITLE)
        assertEquals("servers", ServerDocumentTree.ROOT_DOCUMENT_ID)
        val root = tree.queryDocument("servers")
        assertTrue(root.isDirectory)
        assertEquals(ServerDocumentTree.MIME_TYPE_DIR, root.mimeType)
        // Nothing can be created, renamed or deleted at the top level.
        assertFalse(root.canCreateChildren)
        assertFalse(root.canDelete)
        assertFalse(root.canRename)
        assertEquals(1, tree.serverFolderCount())
    }

    @Test
    fun rootListsOnlyServerFoldersShownByServerName() {
        val second = profiles.createServer(draft("Creative")).id
        File(serversDir, "stray.txt").writeText("not a server")
        File(serversDir, "not-a-uuid").mkdirs()

        val rows = tree.queryChildDocuments("servers")
        assertEquals(setOf("servers/$serverId", "servers/$second"), rows.map { it.documentId }.toSet())
        assertEquals(setOf("Survival", "Creative"), rows.map { it.displayName }.toSet())
        rows.forEach { row ->
            assertTrue(row.isDirectory)
            assertTrue(row.canCreateChildren)
            // Server folders belong to profiles: not renamed, moved or deleted from outside.
            assertFalse(row.canDelete)
            assertFalse(row.canRename)
            assertFalse(row.canMove)
        }
        assertEquals(2, tree.serverFolderCount())
    }

    @Test
    fun serverFolderWithoutProfileShowsItsUuid() {
        val orphan = UUID.randomUUID().toString()
        File(serversDir, orphan).mkdirs()
        val row = tree.queryDocument("servers/$orphan")
        assertEquals(orphan, row.displayName)
    }

    @Test
    fun profilesAndOtherPrivateDataAreNeverExposed() {
        File(filesDir, "settings.json").writeText("{}")
        val profileId = "servers/../profiles/$serverId/server.properties"
        assertNotFound { tree.queryDocument(profileId) }
        assertNotFound { tree.queryDocument("profiles/$serverId") }
        assertNotFound { tree.queryDocument("servers/$serverId/../../settings.json") }
        assertNotFound { tree.fileForOpen("servers/$serverId/../../profiles/$serverId/server.properties", "r") }
        val everything = tree.search("servers", "server")
        assertTrue(everything.none { it.displayName == "server.properties" })
        assertEquals(emptyList<DocumentRow>(), tree.queryChildDocuments(serverDocId))
    }

    @Test
    fun listingAndNavigationReportNamesTypesSizesAndDates() {
        serverFile("world").mkdirs()
        serverFile("world/Main.wld").writeBytes(ByteArray(42))
        serverFile("config.json").writeText("{}")
        serverFile("serverconfig.txt").writeText("port=7777")

        val top = tree.queryChildDocuments(serverDocId)
        assertEquals(listOf("config.json", "serverconfig.txt", "world"), top.map { it.displayName })
        val json = top.first { it.displayName == "config.json" }
        assertEquals("application/json", json.mimeType)
        assertEquals(2L, json.size)
        assertTrue(json.lastModified!! > 0)
        assertTrue(json.canWrite && json.canDelete && json.canRename && json.canMove && json.canCopy)
        assertFalse(json.canCreateChildren)
        assertEquals("text/plain", top.first { it.displayName == "serverconfig.txt" }.mimeType)
        val world = top.first { it.displayName == "world" }
        assertEquals(ServerDocumentTree.MIME_TYPE_DIR, world.mimeType)
        assertEquals(null, world.size)
        assertTrue(world.canCreateChildren)

        val inner = tree.queryChildDocuments(world.documentId).single()
        assertEquals("$serverDocId/world/Main.wld", inner.documentId)
        assertEquals(42L, inner.size)
        assertEquals(ServerDocumentTree.GENERIC_MIME_TYPE, inner.mimeType)
        assertEquals("$serverDocId/world", tree.parentIdOf(inner.documentId))
        assertEquals("servers", tree.parentIdOf(serverDocId))
        assertEquals(null, tree.parentIdOf("servers"))
    }

    @Test
    fun platformMimeLookupIsUsedFirst() {
        val withLookup = ServerDocumentTree(serversDir, mimeForExtension = { if (it == "wld") "application/x-terraria-world" else null })
        assertEquals("application/x-terraria-world", withLookup.mimeTypeOf("Main.WLD"))
        assertEquals("text/plain", withLookup.mimeTypeOf("a.log"))
        assertEquals(ServerDocumentTree.GENERIC_MIME_TYPE, withLookup.mimeTypeOf("README"))
        assertEquals(ServerDocumentTree.GENERIC_MIME_TYPE, withLookup.mimeTypeOf(".hidden"))
    }

    // --- Invalid IDs, traversal and links -----------------------------------------------------

    @Test
    fun invalidAndTraversalIdsAreRejected() {
        listOf(
            "",
            "/",
            "servers/",
            "servers//x",
            "servers/..",
            "servers/.",
            "servers/$serverId/..",
            "servers/$serverId/../..",
            "servers/$serverId/a/../../..",
            "servers/not-a-uuid",
            "servers/${serverId.uppercase()}",
            "servers\\$serverId",
            "servers/$serverId\\..\\..",
            "/servers/$serverId",
            filesDir.absolutePath,
            "${serversDir.absolutePath}/$serverId",
            "profiles",
            "servers/$serverId/\u0000",
            "SERVERS",
        ).forEach { id ->
            assertThrows("id: $id", FileNotFoundException::class.java) { tree.queryDocument(id) }
            assertFalse("id: $id", tree.isChildDocument("servers", id))
        }
    }

    @Test
    fun missingDocumentsAreReportedAsNotFound() {
        assertNotFound { tree.queryDocument("$serverDocId/missing.txt") }
        assertNotFound { tree.queryChildDocuments("$serverDocId/missing") }
        assertNotFound { tree.fileForOpen("$serverDocId/missing.txt", "r") }
        assertNotFound { tree.deleteDocument("$serverDocId/missing.txt") }
        assertNotFound { tree.renameDocument("$serverDocId/missing.txt", "b.txt") }
        assertNotFound { tree.createDocument("$serverDocId/missing", "text/plain", "a.txt") }
        assertNotFound { tree.queryDocument("servers/${UUID.randomUUID()}") }
    }

    @Test
    fun symbolicLinksCannotEscapeOrCrossServers() {
        val outside = tempFolder.newFolder("outside")
        File(outside, "secret.txt").writeText("secret")
        val other = profiles.createServer(draft("Other")).id
        File(serversDir, "$other/private.txt").writeText("other server")
        val toOutside = serverFile("outside-link")
        val toOther = serverFile("other-link")
        val linked = runCatching {
            Files.createSymbolicLink(toOutside.toPath(), outside.toPath())
            Files.createSymbolicLink(toOther.toPath(), File(serversDir, other).toPath())
            Files.createSymbolicLink(serverFile("file-link").toPath(), File(outside, "secret.txt").toPath())
        }.isSuccess
        if (!linked) return // The file system does not support links; nothing to test.

        assertTrue(tree.queryChildDocuments(serverDocId).isEmpty())
        assertNotFound { tree.queryChildDocuments("$serverDocId/outside-link") }
        assertNotFound { tree.queryDocument("$serverDocId/outside-link/secret.txt") }
        assertNotFound { tree.fileForOpen("$serverDocId/file-link", "r") }
        assertNotFound { tree.fileForOpen("$serverDocId/other-link/private.txt", "rw") }
        assertTrue(tree.search(serverDocId, "secret").isEmpty())
    }

    @Test
    fun isChildDocumentFollowsTheIdHierarchy() {
        serverFile("a/b").mkdirs()
        assertTrue(tree.isChildDocument("servers", serverDocId))
        assertTrue(tree.isChildDocument("servers", "$serverDocId/a/b"))
        assertTrue(tree.isChildDocument(serverDocId, "$serverDocId/a/b"))
        assertTrue(tree.isChildDocument("$serverDocId/a", "$serverDocId/a"))
        assertFalse(tree.isChildDocument("$serverDocId/a/b", "$serverDocId/a"))
        assertFalse(tree.isChildDocument("$serverDocId/a", "$serverDocId/ab"))
        assertFalse(tree.isChildDocument("servers/${UUID.randomUUID()}", "$serverDocId/a"))
    }

    // --- Reading and writing ------------------------------------------------------------------

    @Test
    fun openReturnsOnlyRegularFilesInsideServers() {
        serverFile("log.txt").writeText("hello")
        assertEquals(serverFile("log.txt").canonicalFile, tree.fileForOpen("$serverDocId/log.txt", "r"))
        assertEquals(serverFile("log.txt").canonicalFile, tree.fileForOpen("$serverDocId/log.txt", "rwt"))
        assertThrows(IllegalArgumentException::class.java) { tree.fileForOpen("$serverDocId/log.txt", "x") }
        serverFile("dir").mkdirs()
        assertNotFound { tree.fileForOpen("$serverDocId/dir", "r") }
        assertNotFound { tree.fileForOpen(serverDocId, "r") }
        assertNotFound { tree.fileForOpen("servers", "r") }
    }

    // --- Creating, renaming, deleting ---------------------------------------------------------

    @Test
    fun createFilesAndFoldersWithFreeNamesAndExtensions() {
        val folder = tree.createDocument(serverDocId, ServerDocumentTree.MIME_TYPE_DIR, "mods")
        assertEquals("$serverDocId/mods", folder)
        assertTrue(serverFile("mods").isDirectory)

        val again = tree.createDocument(serverDocId, ServerDocumentTree.MIME_TYPE_DIR, "mods")
        assertEquals("$serverDocId/mods (1)", again)

        val notes = tree.createDocument(folder, "text/plain", "notes")
        assertEquals("$serverDocId/mods/notes.txt", notes)
        assertTrue(serverFile("mods/notes.txt").isFile)
        assertEquals("$serverDocId/mods/notes (1).txt", tree.createDocument(folder, "text/plain", "notes.txt"))
        assertEquals("$serverDocId/mods/raw", tree.createDocument(folder, "application/x-unknown", "raw"))

        // Unsafe names are cleaned, never used as paths.
        assertEquals("$serverDocId/mods/.._evil", tree.createDocument(folder, "application/octet-stream", "../evil"))
        assertEquals("$serverDocId/mods/a_b_c", tree.createDocument(folder, "application/octet-stream", "a/b\\c"))
        assertEquals("$serverDocId/mods/untitled", tree.createDocument(folder, "application/octet-stream", " .. "))
        assertFalse(File(serversDir, "evil").exists())
    }

    @Test
    fun nothingCanBeCreatedAtTheTopLevel() {
        assertThrows(DocumentOperationNotAllowedException::class.java) {
            tree.createDocument("servers", ServerDocumentTree.MIME_TYPE_DIR, "new")
        }
        assertFalse(File(serversDir, "new").exists())
    }

    @Test
    fun renameKeepsTheFolderAndNeverOverwrites() {
        serverFile("a.txt").writeText("a")
        serverFile("b.txt").writeText("b")
        val renamed = tree.renameDocument("$serverDocId/a.txt", "c.txt")
        assertEquals("$serverDocId/c.txt", renamed)
        assertEquals("a", serverFile("c.txt").readText())

        val clash = tree.renameDocument(renamed, "b.txt")
        assertEquals("$serverDocId/b (1).txt", clash)
        assertEquals("b", serverFile("b.txt").readText())
        assertEquals("a", serverFile("b (1).txt").readText())

        assertEquals(clash, tree.renameDocument(clash, "b (1).txt"))
        assertEquals("$serverDocId/x_y.txt", tree.renameDocument(clash, "x/y.txt"))
    }

    @Test
    fun serverFoldersAndRootCannotBeRenamedMovedOrDeleted() {
        assertThrows(DocumentOperationNotAllowedException::class.java) { tree.renameDocument(serverDocId, "x") }
        assertThrows(DocumentOperationNotAllowedException::class.java) { tree.deleteDocument(serverDocId) }
        assertThrows(DocumentOperationNotAllowedException::class.java) { tree.deleteDocument("servers") }
        assertThrows(DocumentOperationNotAllowedException::class.java) {
            tree.moveDocument(serverDocId, "servers", serverDocId)
        }
        assertTrue(File(serversDir, serverId).isDirectory)
    }

    @Test
    fun deleteRemovesFoldersRecursivelyButNotLinkTargets() {
        val outside = tempFolder.newFolder("outside")
        val keep = File(outside, "keep.txt").apply { writeText("keep") }
        serverFile("world/backups").mkdirs()
        serverFile("world/backups/1.wld").writeText("1")
        runCatching { Files.createSymbolicLink(serverFile("world/link").toPath(), outside.toPath()) }

        tree.deleteDocument("$serverDocId/world")

        assertFalse(serverFile("world").exists())
        assertEquals("keep", keep.readText())
        assertTrue(File(serversDir, serverId).isDirectory)
    }

    // --- Copy and move ------------------------------------------------------------------------

    @Test
    fun copyAndMoveStayInsideOneServerAndNeverOverwrite() {
        serverFile("world").mkdirs()
        serverFile("world/Main.wld").writeText("world")
        serverFile("backups").mkdirs()
        serverFile("backups/Main.wld").writeText("older")

        val copy = tree.copyDocument("$serverDocId/world/Main.wld", "$serverDocId/backups")
        assertEquals("$serverDocId/backups/Main (1).wld", copy)
        assertEquals("older", serverFile("backups/Main.wld").readText())
        assertEquals("world", serverFile("backups/Main (1).wld").readText())

        val folderCopy = tree.copyDocument("$serverDocId/world", serverDocId)
        assertEquals("$serverDocId/world (1)", folderCopy)
        assertEquals("world", serverFile("world (1)/Main.wld").readText())

        val moved = tree.moveDocument("$serverDocId/world (1)", serverDocId, "$serverDocId/backups")
        assertEquals("$serverDocId/backups/world (1)", moved)
        assertFalse(serverFile("world (1)").exists())

        assertThrows(DocumentOperationNotAllowedException::class.java) {
            tree.moveDocument("$serverDocId/world", serverDocId, "$serverDocId/world")
        }
        assertThrows(IllegalArgumentException::class.java) {
            tree.moveDocument("$serverDocId/world/Main.wld", "$serverDocId/backups", serverDocId)
        }

        val other = profiles.createServer(draft("Other")).id
        assertThrows(DocumentOperationNotAllowedException::class.java) {
            tree.copyDocument("$serverDocId/world", "servers/$other")
        }
        assertThrows(DocumentOperationNotAllowedException::class.java) {
            tree.moveDocument("$serverDocId/world", serverDocId, "servers/$other")
        }
        assertThrows(DocumentOperationNotAllowedException::class.java) {
            tree.copyDocument("$serverDocId/world", "servers")
        }
        assertTrue(File(serversDir, other).list()!!.isEmpty())
    }

    // --- Search -------------------------------------------------------------------------------

    @Test
    fun searchFindsNamesInsideServersOnly() {
        serverFile("world/deep").mkdirs()
        serverFile("world/deep/Boss.wld").writeText("x")
        serverFile("notes.txt").writeText("x")
        val rows = tree.search("servers", "boss")
        assertEquals(listOf("$serverDocId/world/deep/Boss.wld"), rows.map { it.documentId })
        assertTrue(tree.search("servers", "  ").isEmpty())
        // Server folders themselves are not results even when their name matches.
        assertTrue(tree.search("servers", "Survival").isEmpty())
    }

    // --- Shared with the in-app Files screen -------------------------------------------------

    @Test
    fun inAppFilesAndProviderSeeTheSameFiles() {
        val inApp = ServerFiles(PrivateServerStorage.repository(filesDir), serverId)

        // Made in the app, seen by the provider.
        inApp.createDirectory(emptyList(), "config")
        inApp.createTextFile(listOf("config"), "server.cfg")
        assertEquals(
            listOf("$serverDocId/config/server.cfg"),
            tree.queryChildDocuments("$serverDocId/config").map { it.documentId },
        )

        // Made through the provider, seen by the app.
        val created = tree.createDocument("$serverDocId/config", "text/plain", "motd")
        tree.fileForOpen(created, "w").writeText("hello")
        val entries = inApp.listEntries(listOf("config")).map { it.document.name }
        assertEquals(listOf("motd.txt", "server.cfg"), entries.sorted())

        // Renamed in one, gone under the old name in the other.
        tree.renameDocument(created, "welcome.txt")
        assertEquals(listOf("server.cfg", "welcome.txt"), inApp.listEntries(listOf("config")).map { it.document.name }.sorted())
        inApp.delete(listOf(listOf("config", "welcome.txt")))
        assertNotFound { tree.queryDocument("$serverDocId/config/welcome.txt") }

        // One real copy of each file: no mirror folder anywhere else in private storage.
        val all = filesDir.walkTopDown().filter { it.name == "server.cfg" }.toList()
        assertEquals(1, all.size)
    }

    // --- Concurrent changes -------------------------------------------------------------------

    @Test
    fun concurrentCreatesNeverReuseAName() {
        val pool = Executors.newFixedThreadPool(8)
        val start = CountDownLatch(1)
        val ids = java.util.Collections.synchronizedList(ArrayList<String>())
        repeat(40) {
            pool.execute {
                start.await()
                ids += tree.createDocument(serverDocId, "text/plain", "same.txt")
            }
        }
        start.countDown()
        pool.shutdown()
        assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS))
        assertEquals(40, ids.toSet().size)
        assertEquals(40, File(serversDir, serverId).list()!!.size)
    }

    @Test
    fun documentsRemovedMeanwhileAreSkippedOrNotFound() {
        serverFile("gone.txt").writeText("x")
        val id = "$serverDocId/gone.txt"
        assertEquals("gone.txt", tree.queryDocument(id).displayName)
        serverFile("gone.txt").delete()
        assertNotFound { tree.queryDocument(id) }
        assertNotFound { tree.renameDocument(id, "other.txt") }
        assertNotFound { tree.copyDocument(id, serverDocId) }
        assertNotEquals(null, tree.queryChildDocuments(serverDocId))
    }
}
