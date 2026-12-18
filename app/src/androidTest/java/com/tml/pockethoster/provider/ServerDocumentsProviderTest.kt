package com.tml.pockethoster.provider

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tml.pockethoster.data.DirectFileDocumentStore
import com.tml.pockethoster.data.LegacyServerMigrator
import com.tml.pockethoster.data.MigrationJournal
import com.tml.pockethoster.data.PrivateServerStorage
import com.tml.pockethoster.data.ServerFiles
import com.tml.pockethoster.data.ServerRepository
import com.tml.pockethoster.domain.ServerDraft
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.domain.WorldDifficulty
import com.tml.pockethoster.domain.WorldSize
import java.io.File
import java.io.FileNotFoundException
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The real provider, reached through ContentResolver and DocumentsContract the way the system
 * file picker and other apps reach it. Runs in the app's own process against its private
 * storage; every test works in servers it creates and removes again.
 */
@RunWith(AndroidJUnit4::class)
class ServerDocumentsProviderTest {
    private lateinit var context: Context
    private lateinit var resolver: ContentResolver
    private lateinit var authority: String
    private lateinit var profiles: ServerRepository
    private val created = ArrayList<String>()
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

    private fun newServer(name: String): String =
        profiles.createServer(draft(name)).id.also { created += it }

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        resolver = context.contentResolver
        authority = ServerDocumentsProvider.authorityFor(context)
        profiles = ServerRepository(context.filesDir)
        serverId = newServer("Instrumented Server")
        serverDocId = "servers/$serverId"
    }

    @After
    fun tearDown() {
        created.forEach { runCatching { profiles.deleteServer(it) } }
    }

    private fun docUri(id: String): Uri = DocumentsContract.buildDocumentUri(authority, id)
    private fun childrenUri(id: String): Uri = DocumentsContract.buildChildDocumentsUri(authority, id)
    private fun serverFile(path: String) = File(context.filesDir, "servers/$serverId/$path")

    private data class Row(val id: String, val name: String, val mime: String, val size: Long?, val flags: Int)

    private fun rows(uri: Uri): List<Row> {
        val cursor = resolver.query(uri, null, null, null, null) ?: return emptyList()
        return cursor.use {
            val result = ArrayList<Row>()
            while (it.moveToNext()) {
                val sizeIndex = it.getColumnIndexOrThrow(Document.COLUMN_SIZE)
                result += Row(
                    id = it.getString(it.getColumnIndexOrThrow(Document.COLUMN_DOCUMENT_ID)),
                    name = it.getString(it.getColumnIndexOrThrow(Document.COLUMN_DISPLAY_NAME)),
                    mime = it.getString(it.getColumnIndexOrThrow(Document.COLUMN_MIME_TYPE)),
                    size = if (it.isNull(sizeIndex)) null else it.getLong(sizeIndex),
                    flags = it.getInt(it.getColumnIndexOrThrow(Document.COLUMN_FLAGS)),
                )
            }
            result
        }
    }

    // --- Registration and root ------------------------------------------------------------------

    @Test
    fun exactlyOneProviderIsRegisteredForTheDocumentsProviderAction() {
        val providers = context.packageManager
            .queryIntentContentProviders(Intent(DocumentsContract.PROVIDER_INTERFACE), PackageManager.GET_META_DATA)
            .filter { it.providerInfo.packageName == context.packageName }
        assertEquals(1, providers.size)
        val info = providers.single().providerInfo
        assertEquals(authority, info.authority)
        assertTrue(info.exported)
        assertTrue(info.grantUriPermissions)
        assertEquals(android.Manifest.permission.MANAGE_DOCUMENTS, info.readPermission)
        assertEquals(android.Manifest.permission.MANAGE_DOCUMENTS, info.writePermission)
    }

    @Test
    fun rootsHaveOneRootWithStableIdTitleAndFlags() {
        val cursor = requireNotNull(resolver.query(DocumentsContract.buildRootsUri(authority), null, null, null, null))
        cursor.use {
            assertEquals(1, it.count)
            it.moveToFirst()
            assertEquals("tml-pocket-hoster-servers", it.getString(it.getColumnIndexOrThrow(Root.COLUMN_ROOT_ID)))
            assertEquals("tML Pocket Hoster — Servers", it.getString(it.getColumnIndexOrThrow(Root.COLUMN_TITLE)))
            assertEquals("servers", it.getString(it.getColumnIndexOrThrow(Root.COLUMN_DOCUMENT_ID)))
            val flags = it.getInt(it.getColumnIndexOrThrow(Root.COLUMN_FLAGS))
            assertTrue(flags and Root.FLAG_SUPPORTS_CREATE != 0)
            assertTrue(flags and Root.FLAG_SUPPORTS_IS_CHILD != 0)
            assertTrue(flags and Root.FLAG_LOCAL_ONLY != 0)
            val summary = it.getString(it.getColumnIndexOrThrow(Root.COLUMN_SUMMARY))
            assertTrue(summary, summary.endsWith("server") || summary.endsWith("servers"))
            assertTrue(it.getLong(it.getColumnIndexOrThrow(Root.COLUMN_AVAILABLE_BYTES)) > 0)
        }
        // Asking again gives the same single root.
        resolver.query(DocumentsContract.buildRootsUri(authority), null, null, null, null)!!.use {
            assertEquals(1, it.count)
        }
    }

    // --- Listing and navigation ---------------------------------------------------------------

    @Test
    fun rootListsServerFoldersByNameAndNothingElse() {
        File(context.filesDir, "servers/stray.txt").writeText("x")
        try {
            val children = rows(childrenUri("servers"))
            val mine = children.single { it.id == serverDocId }
            assertEquals("Instrumented Server", mine.name)
            assertEquals(Document.MIME_TYPE_DIR, mine.mime)
            assertTrue(mine.flags and Document.FLAG_DIR_SUPPORTS_CREATE != 0)
            assertEquals(0, mine.flags and Document.FLAG_SUPPORTS_DELETE)
            assertEquals(0, mine.flags and Document.FLAG_SUPPORTS_RENAME)
            assertTrue(children.none { it.name == "stray.txt" })
            assertTrue(children.all { it.id.startsWith("servers/") })
        } finally {
            File(context.filesDir, "servers/stray.txt").delete()
        }
    }

    @Test
    fun profilesAndOtherPrivateFilesAreNotReachable() {
        assertTrue(File(context.filesDir, "profiles/$serverId/server.properties").isFile)
        // Walk everything the provider shows below this server and the root.
        val seen = ArrayList<Row>()
        val queue = ArrayDeque(listOf("servers"))
        while (queue.isNotEmpty()) {
            val id = queue.removeFirst()
            rows(childrenUri(id)).forEach { row ->
                seen += row
                if (row.mime == Document.MIME_TYPE_DIR) queue += row.id
            }
        }
        assertTrue(seen.none { it.name == "server.properties" })
        listOf(
            "profiles/$serverId/server.properties",
            "servers/../profiles/$serverId/server.properties",
            "$serverDocId/../../profiles/$serverId/server.properties",
            context.filesDir.absolutePath,
        ).forEach { id ->
            assertNull(id, resolver.query(docUri(id), null, null, null, null))
            assertThrows(id, FileNotFoundException::class.java) { resolver.openFileDescriptor(docUri(id), "r")?.close() }
        }
    }

    // --- Reading, writing, creating, renaming, deleting ------------------------------------------

    @Test
    fun createWriteReadRenameAndDeleteAFile() {
        val created = requireNotNull(DocumentsContract.createDocument(resolver, docUri(serverDocId), "text/plain", "motd"))
        assertEquals("$serverDocId/motd.txt", DocumentsContract.getDocumentId(created))
        resolver.openOutputStream(created, "w")!!.use { it.write("Welcome!".toByteArray()) }
        assertEquals("Welcome!", serverFile("motd.txt").readText())
        assertEquals("Welcome!", resolver.openInputStream(created)!!.use { it.readBytes().decodeToString() })

        val row = rows(docUri(DocumentsContract.getDocumentId(created))).single()
        assertEquals(8L, row.size)
        assertEquals("text/plain", row.mime)
        assertTrue(row.flags and Document.FLAG_SUPPORTS_WRITE != 0)
        assertTrue(row.flags and Document.FLAG_SUPPORTS_DELETE != 0)
        assertTrue(row.flags and Document.FLAG_SUPPORTS_RENAME != 0)

        val renamed = requireNotNull(DocumentsContract.renameDocument(resolver, created, "welcome.txt"))
        assertEquals("$serverDocId/welcome.txt", DocumentsContract.getDocumentId(renamed))
        assertFalse(serverFile("motd.txt").exists())
        assertEquals("Welcome!", serverFile("welcome.txt").readText())

        assertTrue(DocumentsContract.deleteDocument(resolver, renamed))
        assertFalse(serverFile("welcome.txt").exists())
    }

    @Test
    fun createFoldersAndNestedFiles() {
        val folder = requireNotNull(
            DocumentsContract.createDocument(resolver, docUri(serverDocId), Document.MIME_TYPE_DIR, "world"),
        )
        val again = requireNotNull(
            DocumentsContract.createDocument(resolver, docUri(serverDocId), Document.MIME_TYPE_DIR, "world"),
        )
        assertEquals("$serverDocId/world (1)", DocumentsContract.getDocumentId(again))
        val file = requireNotNull(
            DocumentsContract.createDocument(resolver, folder, "application/octet-stream", "Main.wld"),
        )
        assertEquals("$serverDocId/world/Main.wld", DocumentsContract.getDocumentId(file))
        assertTrue(serverFile("world/Main.wld").isFile)
        val listed = rows(childrenUri("$serverDocId/world"))
        assertEquals(listOf("Main.wld"), listed.map { it.name })
    }

    @Test
    fun serverFoldersCannotBeDeletedOrRenamedAndNothingIsCreatedAtTheTop() {
        // Refused operations either throw or report failure, depending on the Android version.
        assertFalse(runCatching { DocumentsContract.deleteDocument(resolver, docUri(serverDocId)) }.getOrDefault(false))
        assertNull(runCatching { DocumentsContract.renameDocument(resolver, docUri(serverDocId), "x") }.getOrNull())
        assertTrue(File(context.filesDir, "servers/$serverId").isDirectory)
        assertNull(
            runCatching {
                DocumentsContract.createDocument(resolver, docUri("servers"), Document.MIME_TYPE_DIR, "top")
            }.getOrNull(),
        )
        assertFalse(File(context.filesDir, "servers/top").exists())
    }

    @Test
    fun copyAndMoveWithinAServer() {
        serverFile("world").mkdirs()
        serverFile("world/Main.wld").writeText("world")
        serverFile("backups").mkdirs()
        val copy = requireNotNull(
            DocumentsContract.copyDocument(resolver, docUri("$serverDocId/world/Main.wld"), docUri("$serverDocId/backups")),
        )
        assertEquals("$serverDocId/backups/Main.wld", DocumentsContract.getDocumentId(copy))
        val moved = requireNotNull(
            DocumentsContract.moveDocument(
                resolver,
                docUri("$serverDocId/world/Main.wld"),
                docUri("$serverDocId/world"),
                docUri(serverDocId),
            ),
        )
        assertEquals("$serverDocId/Main.wld", DocumentsContract.getDocumentId(moved))
        assertEquals("world", serverFile("Main.wld").readText())
        assertEquals("world", serverFile("backups/Main.wld").readText())
        assertFalse(serverFile("world/Main.wld").exists())

        val other = newServer("Other Server")
        assertNull(
            runCatching {
                DocumentsContract.copyDocument(resolver, docUri("$serverDocId/Main.wld"), docUri("servers/$other"))
            }.getOrNull(),
        )
        assertTrue(File(context.filesDir, "servers/$other").list()!!.isEmpty())
    }

    @Test
    fun searchFindsFilesInServers() {
        serverFile("world").mkdirs()
        serverFile("world/UniqueBossName.wld").writeText("x")
        val uri = DocumentsContract.buildSearchDocumentsUri(authority, ServerDocumentTree.ROOT_ID, "uniquebossname")
        // Android 10+ passes the search as query arguments (as the system picker does).
        val cursor = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val args = Bundle().apply { putString(DocumentsContract.QUERY_ARG_DISPLAY_NAME, "uniquebossname") }
            resolver.query(uri, null, args, null)
        } else {
            resolver.query(uri, null, null, null, null)
        }
        val ids = requireNotNull(cursor).use {
            val result = ArrayList<String>()
            while (it.moveToNext()) result += it.getString(it.getColumnIndexOrThrow(Document.COLUMN_DOCUMENT_ID))
            result
        }
        assertEquals(listOf("$serverDocId/world/UniqueBossName.wld"), ids)
    }

    // --- Trees, invalid IDs, missing files --------------------------------------------------------

    @Test
    fun treeAccessStaysInsideItsFolder() {
        val other = newServer("Neighbour")
        File(context.filesDir, "servers/$other/secret.txt").writeText("x")
        serverFile("inside.txt").writeText("x")
        val tree = DocumentsContract.buildTreeDocumentUri(authority, serverDocId)
        val inside = DocumentsContract.buildDocumentUriUsingTree(tree, "$serverDocId/inside.txt")
        assertNotNull(resolver.query(inside, null, null, null, null)?.also { it.close() })
        val outside = DocumentsContract.buildDocumentUriUsingTree(tree, "servers/$other/secret.txt")
        assertThrows(SecurityException::class.java) { resolver.query(outside, null, null, null, null)?.close() }
        val traversal = DocumentsContract.buildDocumentUriUsingTree(tree, "$serverDocId/../$other/secret.txt")
        assertThrows(SecurityException::class.java) { resolver.query(traversal, null, null, null, null)?.close() }
    }

    @Test
    fun missingAndInvalidDocumentsFailCleanly() {
        serverFile("gone.txt").writeText("x")
        val uri = docUri("$serverDocId/gone.txt")
        assertNotNull(resolver.query(uri, null, null, null, null)?.also { it.close() })
        serverFile("gone.txt").delete()
        assertNull(resolver.query(uri, null, null, null, null))
        assertThrows(FileNotFoundException::class.java) { resolver.openFileDescriptor(uri, "r")?.close() }
        listOf("servers/", "servers/not-a-uuid", "servers/$serverId/\u0000x", "../../etc").forEach { id ->
            assertNull(id, resolver.query(docUri(id), null, null, null, null))
        }
    }

    // --- Notifications and the in-app Files screen -----------------------------------------------

    @Test
    fun changesNotifyObserversOfTheFolder() {
        val thread = HandlerThread("observer").apply { start() }
        val latch = CountDownLatch(1)
        val observer = object : ContentObserver(Handler(thread.looper)) {
            override fun onChange(selfChange: Boolean) = latch.countDown()
        }
        resolver.registerContentObserver(childrenUri(serverDocId), true, observer)
        try {
            DocumentsContract.createDocument(resolver, docUri(serverDocId), "text/plain", "notify")
            assertTrue(latch.await(5, TimeUnit.SECONDS))
        } finally {
            resolver.unregisterContentObserver(observer)
            thread.quitSafely()
        }
    }

    @Test
    fun inAppNotificationReachesPickerObservers() {
        val thread = HandlerThread("observer").apply { start() }
        val latch = CountDownLatch(1)
        val observer = object : ContentObserver(Handler(thread.looper)) {
            override fun onChange(selfChange: Boolean) = latch.countDown()
        }
        resolver.registerContentObserver(childrenUri(serverDocId), false, observer)
        try {
            ServerDocumentsProvider.notifyAll(context)
            assertTrue(latch.await(5, TimeUnit.SECONDS))
        } finally {
            resolver.unregisterContentObserver(observer)
            thread.quitSafely()
        }
    }

    @Test
    fun inAppFilesAndProviderShareTheSameFiles() {
        val inApp = ServerFiles(PrivateServerStorage.repository(context.filesDir), serverId)
        inApp.createDirectory(emptyList(), "config")
        inApp.createTextFile(listOf("config"), "server.cfg")
        assertEquals(listOf("server.cfg"), rows(childrenUri("$serverDocId/config")).map { it.name })

        DocumentsContract.createDocument(resolver, docUri("$serverDocId/config"), "text/plain", "from-picker")
        assertEquals(
            listOf("from-picker.txt", "server.cfg"),
            inApp.listEntries(listOf("config")).map { it.document.name }.sorted(),
        )
        inApp.delete(listOf(listOf("config", "server.cfg")))
        assertEquals(listOf("from-picker.txt"), rows(childrenUri("$serverDocId/config")).map { it.name })
    }

    @Test
    fun concurrentCreatesGetDistinctNames() {
        val pool = Executors.newFixedThreadPool(6)
        val ids = Collections.synchronizedList(ArrayList<String>())
        val start = CountDownLatch(1)
        repeat(24) {
            pool.execute {
                start.await()
                DocumentsContract.createDocument(resolver, docUri(serverDocId), "text/plain", "race")
                    ?.let { ids += DocumentsContract.getDocumentId(it) }
            }
        }
        start.countDown()
        pool.shutdown()
        assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS))
        assertEquals(24, ids.toSet().size)
        assertEquals(24, File(context.filesDir, "servers/$serverId").list()!!.size)
    }

    // --- Migration ------------------------------------------------------------------------------

    @Test
    fun migratedFilesShowUpInTheProviderAndOriginalsStay() {
        val old = File(context.cacheDir, "old-shared-${System.nanoTime()}").canonicalFile
        val oldServers = File(old, "tML Pocket Hoster/servers/$serverId/world").apply { mkdirs() }
        File(oldServers, "Old.wld").writeText("old world")
        val staging = File(context.cacheDir, "migration-staging-test")
        val journalFile = File(context.cacheDir, "migration-journal-test.properties")
        try {
            val migrator = LegacyServerMigrator(
                PrivateServerStorage.serversDir(context.filesDir),
                staging,
                MigrationJournal(journalFile),
            )
            val report = migrator.migrate(
                DirectFileDocumentStore(old),
                File(old, "tML Pocket Hoster/servers").absolutePath,
                setOf(serverId),
                "test",
            )
            assertTrue(report.isComplete)
            assertEquals(1, report.copiedFiles)
            assertEquals(listOf("Old.wld"), rows(childrenUri("$serverDocId/world")).map { it.name })
            assertEquals("old world", File(oldServers, "Old.wld").readText())

            // Running it again (e.g. after an interruption) copies nothing twice.
            val again = migrator.migrate(
                DirectFileDocumentStore(old),
                File(old, "tML Pocket Hoster/servers").absolutePath,
                setOf(serverId),
                "test",
            )
            assertEquals(0, again.copiedFiles)
            assertEquals(1, again.alreadyPresent)
        } finally {
            old.deleteRecursively()
            staging.deleteRecursively()
            journalFile.delete()
        }
    }
}
