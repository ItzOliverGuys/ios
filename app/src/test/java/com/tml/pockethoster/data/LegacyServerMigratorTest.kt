package com.tml.pockethoster.data

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Moving server files from the old shared folder into private storage. */
class LegacyServerMigratorTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var oldRoot: File
    private lateinit var oldServers: File
    private lateinit var filesDir: File
    private lateinit var serversDir: File
    private lateinit var journal: MigrationJournal
    private lateinit var migrator: LegacyServerMigrator
    private lateinit var serverId: String
    private val sourceKey = "content://com.android.externalstorage.documents/tree/primary%3AtML%20Pocket%20Hoster"

    @Before
    fun setUp() {
        oldRoot = tempFolder.newFolder("shared").canonicalFile
        oldServers = File(oldRoot, "tML Pocket Hoster/servers").apply { mkdirs() }
        filesDir = tempFolder.newFolder("files").canonicalFile
        serversDir = PrivateServerStorage.serversDir(filesDir)
        val migrationDir = PrivateServerStorage.migrationDir(filesDir)
        journal = MigrationJournal(File(migrationDir, "journal.properties"))
        migrator = LegacyServerMigrator(serversDir, File(migrationDir, "staging"), journal)
        serverId = UUID.randomUUID().toString()
        File(serversDir, serverId).mkdirs()
    }

    private fun old(path: String, text: String): File =
        File(oldServers, path).apply {
            parentFile!!.mkdirs()
            writeText(text)
        }

    private fun run(store: SharedDocumentStore = DirectFileDocumentStore(oldRoot), known: Set<String> = setOf(serverId)) =
        migrator.migrate(store, oldServers.absolutePath, known, sourceKey)

    @Test
    fun copiesKnownServerFoldersKeepingUuidStructureAndOriginals() {
        old("$serverId/world/Main.wld", "world")
        old("$serverId/serverconfig.txt", "port=7777")
        File(oldServers, "$serverId/mods/empty").mkdirs()

        val report = run()

        assertTrue(report.isComplete)
        assertEquals(1, report.servers)
        assertEquals(2, report.copiedFiles)
        assertEquals("world", File(serversDir, "$serverId/world/Main.wld").readText())
        assertEquals("port=7777", File(serversDir, "$serverId/serverconfig.txt").readText())
        assertTrue(File(serversDir, "$serverId/mods/empty").isDirectory)
        // Originals are never touched.
        assertEquals("world", File(oldServers, "$serverId/world/Main.wld").readText())
        assertTrue(journal.isCompleted(sourceKey))
        // No staging leftovers inside the exposed tree or beside it.
        assertTrue(File(filesDir, "migration/staging").list()!!.isEmpty())
        assertTrue(serversDir.walkTopDown().none { it.name.endsWith(".part") })
    }

    @Test
    fun existingPrivateFilesAreNeverOverwritten() {
        old("$serverId/same.txt", "same")
        old("$serverId/differs.txt", "old version")
        File(serversDir, "$serverId/same.txt").writeText("same")
        File(serversDir, "$serverId/differs.txt").writeText("newer version made in the app")

        val report = run()

        assertTrue(report.isComplete)
        assertEquals(0, report.copiedFiles)
        assertEquals(1, report.alreadyPresent)
        assertEquals(listOf("$serverId/differs.txt"), report.conflicts)
        assertEquals("newer version made in the app", File(serversDir, "$serverId/differs.txt").readText())
    }

    @Test
    fun foldersWithoutAMatchingServerAreLeftAndReported() {
        val orphan = UUID.randomUUID().toString()
        old("$orphan/world.wld", "orphan")
        old("notes/readme.txt", "not a server")

        val report = run()

        assertEquals(listOf(orphan, "notes").sorted(), report.skippedFolders.sorted())
        assertFalse(File(serversDir, orphan).exists())
        assertFalse(File(serversDir, "notes").exists())
    }

    @Test
    fun noOldDataIsANoOp() {
        val report = run()
        assertTrue(report.isComplete)
        assertEquals(0, report.copiedFiles)
        assertFalse(report.movedAnything)
        assertTrue(File(serversDir, serverId).list()!!.isEmpty())
    }

    /** A store that fails reading chosen files, like a provider that drops a read midway. */
    private class FlakyStore(private val delegate: SharedDocumentStore, var failing: Set<String>) :
        SharedDocumentStore by delegate {
        override fun openInputStream(documentId: String): InputStream {
            if (failing.any { documentId.endsWith(it) }) throw IOException("read failed")
            return delegate.openInputStream(documentId)
        }
    }

    @Test
    fun partialFailureIsReportedAndARetryFinishesOnlyWhatIsMissing() {
        old("$serverId/a.txt", "a")
        old("$serverId/b.txt", "b")
        old("$serverId/c.txt", "c")
        val flaky = FlakyStore(DirectFileDocumentStore(oldRoot), setOf("b.txt"))

        val first = run(flaky)
        assertFalse(first.isComplete)
        assertEquals(2, first.copiedFiles)
        assertEquals(listOf("$serverId/b.txt"), first.failures.map { it.name })
        assertFalse(File(serversDir, "$serverId/b.txt").exists())
        assertFalse(journal.isCompleted(sourceKey))
        assertEquals(1, journal.lastSummary(sourceKey)!!.failures)

        flaky.failing = emptySet()
        val retry = run(flaky)
        assertTrue(retry.isComplete)
        assertEquals(1, retry.copiedFiles)
        assertEquals(2, retry.alreadyPresent)
        assertEquals("b", File(serversDir, "$serverId/b.txt").readText())
        assertTrue(journal.isCompleted(sourceKey))
        assertEquals(3, journal.lastSummary(sourceKey)!!.copiedFiles)
    }

    @Test
    fun interruptedRunLeavesNoPartialFileAndIsFinishedNextTime() {
        old("$serverId/world.wld", "world data")
        // A crash mid-copy leaves a staged part and a "started" journal entry, nothing else.
        journal.markStarted(sourceKey)
        val staging = File(filesDir, "migration/staging").apply { mkdirs() }
        File(staging, "migrate-123.part").writeText("world")
        assertNull(journal.lastSummary(sourceKey))
        assertFalse(journal.isCompleted(sourceKey))

        val report = run()

        assertTrue(report.isComplete)
        assertEquals("world data", File(serversDir, "$serverId/world.wld").readText())
        assertFalse(File(staging, "migrate-123.part").exists())
        assertTrue(journal.isCompleted(sourceKey))
    }

    /** A store whose reported size does not match the bytes it returns. */
    private class TruncatingStore(private val delegate: SharedDocumentStore) : SharedDocumentStore by delegate {
        override fun listChildren(parentId: String): List<SharedDocument> =
            delegate.listChildren(parentId).map { if (it.isDirectory) it else it.copy(sizeBytes = (it.sizeBytes ?: 0) + 10) }
    }

    @Test
    fun aCopyThatDoesNotVerifyIsNotPutInPlace() {
        old("$serverId/world.wld", "world")
        val report = run(TruncatingStore(DirectFileDocumentStore(oldRoot)))
        assertFalse(report.isComplete)
        assertTrue(report.failures.single().message.contains("incomplete"))
        assertFalse(File(serversDir, "$serverId/world.wld").exists())
    }

    /** A store whose permission was revoked: every call is refused. */
    private class RevokedStore(delegate: SharedDocumentStore) : SharedDocumentStore by delegate {
        override fun listChildren(parentId: String): List<SharedDocument> =
            throw SecurityException("Permission Denial")
    }

    @Test
    fun revokedAccessIsReportedAndChangesNothing() {
        old("$serverId/world.wld", "world")
        val report = run(RevokedStore(DirectFileDocumentStore(oldRoot)))
        assertFalse(report.isComplete)
        assertTrue(report.failures.single().error is SecurityException)
        assertTrue(File(serversDir, serverId).list()!!.isEmpty())
        assertFalse(journal.isCompleted(sourceKey))
    }

    @Test
    fun aFileInTheWayOfAFolderIsAConflictNotAnOverwrite() {
        old("$serverId/world/Main.wld", "world")
        File(serversDir, "$serverId/world").writeText("a file named world")
        val report = run()
        assertEquals(listOf("$serverId/world"), report.conflicts)
        assertEquals("a file named world", File(serversDir, "$serverId/world").readText())
    }
}
