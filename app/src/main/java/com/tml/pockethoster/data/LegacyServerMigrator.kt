package com.tml.pockethoster.data

import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.Properties

/**
 * What one run of [LegacyServerMigrator] did. Files are counted, not listed, except for the
 * ones that need the user's attention.
 */
data class MigrationReport(
    /** Server folders that were found in the old location and have a matching profile. */
    val servers: Int = 0,
    /** Files copied into private storage and verified by this run. */
    val copiedFiles: Int = 0,
    /** Files already in private storage with identical content (e.g. from an earlier, interrupted run). */
    val alreadyPresent: Int = 0,
    /** Server-relative paths that already existed in private storage with other content; both kept. */
    val conflicts: List<String> = emptyList(),
    /** Items that could not be copied or verified, with the reason. Retrying copies only these. */
    val failures: List<BatchFailure> = emptyList(),
    /** Folders in the old `servers` folder that match no server profile here; left where they are. */
    val skippedFolders: List<String> = emptyList(),
) {
    /** True when every file of every known server is now in private storage and verified. */
    val isComplete: Boolean get() = failures.isEmpty()
    val movedAnything: Boolean get() = copiedFiles > 0
}

/**
 * Copies server folders from the old shared-storage location (the folder chosen in earlier
 * versions, reached through the Storage Access Framework) into private storage at
 * `<filesDir>/servers/<uuid>/`.
 *
 * Rules:
 * - Only folders named with the UUID of an existing server profile are copied; their UUID is
 *   kept, so each folder stays attached to its server. Other folders are reported and left.
 * - Nothing in private storage is overwritten. A file that already exists there with the same
 *   content counts as done; one with different content is reported as a conflict and kept.
 * - Each file is written to a staging folder outside `servers/` first, its SHA-256 compared with
 *   the bytes read from the source, and only then moved into place in one rename. An interrupted
 *   run therefore never leaves a half-written file among the server files, and running again
 *   finishes the job (the [journal] records progress and completion).
 * - The old files are never changed or deleted. The user is told they can remove them.
 * - A failure affects only that item; the rest still migrate and the failure is reported.
 */
class LegacyServerMigrator(
    private val serversDir: File,
    private val stagingDir: File,
    private val journal: MigrationJournal,
) {
    /**
     * Migrates every server folder found in [sourceServersId] (the old `servers` folder in
     * [source]). [knownServerIds] are the server profiles that exist in private storage.
     * [sourceKey] identifies the old location in the journal.
     */
    fun migrate(
        source: SharedDocumentStore,
        sourceServersId: String,
        knownServerIds: Set<String>,
        sourceKey: String,
    ): MigrationReport {
        journal.markStarted(sourceKey)
        resetStaging()
        val failures = ArrayList<BatchFailure>()
        val conflicts = ArrayList<String>()
        val skipped = ArrayList<String>()
        var servers = 0
        val counts = Counts()

        val folders = try {
            source.listChildren(sourceServersId)
        } catch (error: Exception) {
            val report = MigrationReport(failures = listOf(BatchFailure("servers", failureMessage(error), error)))
            journal.markFinished(sourceKey, report)
            return report
        }
        for (folder in folders.sortedBy { it.name }) {
            if (!folder.isDirectory) continue
            if (!SharedStorageRepository.isValidServerId(folder.name) || folder.name !in knownServerIds) {
                if (SharedStorageRepository.isSafeSegment(folder.name)) skipped += folder.name
                continue
            }
            servers++
            val target = File(serversDir, folder.name)
            try {
                ensureDirectory(target)
                copyFolder(source, folder, target, folder.name, counts, conflicts, failures)
            } catch (error: Exception) {
                failures += BatchFailure(folder.name, failureMessage(error), error)
            }
        }
        resetStaging()
        val report = MigrationReport(
            servers = servers,
            copiedFiles = counts.copied,
            alreadyPresent = counts.present,
            conflicts = conflicts,
            failures = failures,
            skippedFolders = skipped,
        )
        journal.markFinished(sourceKey, report)
        return report
    }

    private class Counts(var copied: Int = 0, var present: Int = 0)

    private fun copyFolder(
        source: SharedDocumentStore,
        folder: SharedDocument,
        target: File,
        label: String,
        counts: Counts,
        conflicts: MutableList<String>,
        failures: MutableList<BatchFailure>,
    ) {
        val children = source.listChildren(folder.id)
        for (child in children.sortedBy { it.name }) {
            if (!SharedStorageRepository.isSafeSegment(child.name)) continue
            val childLabel = "$label/${child.name}"
            val destination = File(target, child.name)
            try {
                if (FileTrees.isSymlink(destination)) throw IOException("a link with that name is in the way")
                if (child.isDirectory) {
                    if (destination.exists() && !destination.isDirectory) {
                        conflicts += childLabel
                        continue
                    }
                    ensureDirectory(destination)
                    copyFolder(source, child, destination, childLabel, counts, conflicts, failures)
                } else {
                    copyFile(source, child, destination, childLabel, counts, conflicts)
                }
            } catch (error: Exception) {
                failures += BatchFailure(childLabel, failureMessage(error), error)
            }
        }
    }

    private fun copyFile(
        source: SharedDocumentStore,
        document: SharedDocument,
        destination: File,
        label: String,
        counts: Counts,
        conflicts: MutableList<String>,
    ) {
        if (destination.exists()) {
            if (destination.isFile && sameContent(source, document, destination)) {
                counts.present++
            } else {
                conflicts += label
            }
            return
        }
        val staged = File.createTempFile("migrate-", ".part", stagingDir)
        try {
            val digest = MessageDigest.getInstance(HASH)
            source.openInputStream(document.id).use { raw ->
                DigestInputStream(raw, digest).use { input ->
                    staged.outputStream().use { output -> input.copyTo(output) }
                }
            }
            val expected = digest.digest()
            val expectedSize = document.sizeBytes
            if (expectedSize != null && staged.length() != expectedSize) {
                throw IOException("copy is incomplete (${staged.length()} of $expectedSize bytes)")
            }
            if (!expected.contentEquals(hashOf(staged))) {
                throw IOException("copy does not match the original")
            }
            try {
                // Same file system (both in filesDir): a rename, so the file appears complete.
                Files.move(staged.toPath(), destination.toPath())
            } catch (_: FileAlreadyExistsException) {
                // Created meanwhile (e.g. through the system picker); keep what is there.
                conflicts += label
                return
            }
            counts.copied++
        } finally {
            staged.delete()
        }
    }

    private fun sameContent(source: SharedDocumentStore, document: SharedDocument, existing: File): Boolean {
        val size = document.sizeBytes
        if (size != null && size != existing.length()) return false
        val digest = MessageDigest.getInstance(HASH)
        source.openInputStream(document.id).use { raw ->
            DigestInputStream(raw, digest).use { input -> drain(input) }
        }
        return digest.digest().contentEquals(hashOf(existing))
    }

    private fun hashOf(file: File): ByteArray {
        val digest = MessageDigest.getInstance(HASH)
        FileInputStream(file).use { raw ->
            DigestInputStream(raw, digest).use { input -> drain(input) }
        }
        return digest.digest()
    }

    /** Reads [input] to the end (OutputStream.nullOutputStream() needs API 33). */
    private fun drain(input: java.io.InputStream) {
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (input.read(buffer) >= 0) {
            // Only the digest is wanted.
        }
    }

    private fun ensureDirectory(directory: File) {
        if (directory.isDirectory) return
        if (directory.exists()) throw IOException("a file with that name is in the way")
        if (!directory.mkdirs() && !directory.isDirectory) throw IOException("could not create folder")
    }

    /** Removes leftovers of an interrupted run; they never reached the server folders. */
    private fun resetStaging() {
        if (stagingDir.exists()) FileTrees.deleteSafely(stagingDir)
        if (!stagingDir.mkdirs() && !stagingDir.isDirectory) throw IOException("Unable to prepare migration")
    }

    private companion object {
        const val HASH = "SHA-256"
    }
}

/**
 * The migration journal: one small properties file outside the exposed tree recording, per old
 * location, whether a run is in progress or finished and what the last run reported. A run that
 * was interrupted (state "started") is simply run again; a run that finished with no failures
 * is "completed" and is not repeated automatically.
 */
class MigrationJournal(private val file: File) {
    private val lock = Any()

    fun isCompleted(sourceKey: String): Boolean = state(sourceKey) == STATE_COMPLETED

    fun state(sourceKey: String): String? = synchronized(lock) { load().getProperty(key(sourceKey, "state")) }

    /** The last finished run's counts for [sourceKey], or null when none finished yet. */
    fun lastSummary(sourceKey: String): MigrationSummary? = synchronized(lock) {
        val properties = load()
        val state = properties.getProperty(key(sourceKey, "state")) ?: return null
        if (state == STATE_STARTED && properties.getProperty(key(sourceKey, "copied")) == null) return null
        MigrationSummary(
            completed = state == STATE_COMPLETED,
            interrupted = state == STATE_STARTED,
            copiedFiles = properties.getProperty(key(sourceKey, "copied"))?.toIntOrNull() ?: 0,
            alreadyPresent = properties.getProperty(key(sourceKey, "present"))?.toIntOrNull() ?: 0,
            conflicts = properties.getProperty(key(sourceKey, "conflicts"))?.toIntOrNull() ?: 0,
            failures = properties.getProperty(key(sourceKey, "failures"))?.toIntOrNull() ?: 0,
            firstFailure = properties.getProperty(key(sourceKey, "firstFailure")),
            skippedFolders = properties.getProperty(key(sourceKey, "skipped"))?.toIntOrNull() ?: 0,
        )
    }

    fun markStarted(sourceKey: String) = update { it.setProperty(key(sourceKey, "state"), STATE_STARTED) }

    fun markFinished(sourceKey: String, report: MigrationReport) = update { properties ->
        // Counts accumulate over retries for what was copied; the rest describe the last run.
        val previousCopied = properties.getProperty(key(sourceKey, "copied"))?.toIntOrNull() ?: 0
        properties.setProperty(key(sourceKey, "state"), if (report.isComplete) STATE_COMPLETED else STATE_PARTIAL)
        properties.setProperty(key(sourceKey, "copied"), (previousCopied + report.copiedFiles).toString())
        properties.setProperty(key(sourceKey, "present"), report.alreadyPresent.toString())
        properties.setProperty(key(sourceKey, "conflicts"), report.conflicts.size.toString())
        properties.setProperty(key(sourceKey, "failures"), report.failures.size.toString())
        properties.setProperty(key(sourceKey, "skipped"), report.skippedFolders.size.toString())
        val first = report.failures.firstOrNull()
        if (first != null) {
            properties.setProperty(key(sourceKey, "firstFailure"), "${first.name} (${first.message})".take(300))
        } else {
            properties.remove(key(sourceKey, "firstFailure"))
        }
    }

    private fun key(sourceKey: String, field: String) = "${sourceKey.hashCode().toUInt()}.$field"

    private inline fun update(change: (Properties) -> Unit) {
        synchronized(lock) {
            val properties = load()
            change(properties)
            file.parentFile?.mkdirs()
            val temp = File(file.parentFile, "${file.name}.tmp")
            temp.outputStream().use { properties.store(it, null) }
            if (!temp.renameTo(file)) {
                file.delete()
                if (!temp.renameTo(file)) throw IOException("Unable to save migration progress")
            }
        }
    }

    private fun load(): Properties = Properties().apply {
        if (file.isFile) runCatching { file.inputStream().use { load(it) } }
    }

    companion object {
        const val STATE_STARTED = "started"
        const val STATE_PARTIAL = "partial"
        const val STATE_COMPLETED = "completed"
    }
}

data class MigrationSummary(
    val completed: Boolean,
    val interrupted: Boolean,
    val copiedFiles: Int,
    val alreadyPresent: Int,
    val conflicts: Int,
    val failures: Int,
    val firstFailure: String?,
    val skippedFolders: Int,
)
