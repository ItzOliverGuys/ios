package com.tml.pockethoster.data

import com.tml.pockethoster.service.ConsoleLine
import java.io.Closeable
import java.io.File
import java.io.FileWriter
import java.io.PrintWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

data class ConsoleSessionMeta(
    val id: String,
    val startedAtMillis: Long,
    val endedAtMillis: Long? = null,
    val exitCode: Int? = null,
    val statusSummary: String? = null,
    val lineCount: Int = 0,
) {
    fun formatLabel(): String {
        val fmt = SimpleDateFormat("MMM d · HH:mm", Locale.US)
        val dateStr = fmt.format(Date(startedAtMillis))
        return when {
            endedAtMillis == null -> "$dateStr · Live"
            exitCode != null -> "$dateStr · exit $exitCode"
            else -> dateStr
        }
    }
}

/**
 * Isolated per-server console session log store under:
 * `<filesDir>/servers/<serverId>/logs/sessions/`.
 *
 * Each server run gets its own timestamped `.log` file and metadata entry in `sessions.json`,
 * while also mirroring to `logs/latest.log` for backwards compatibility.
 * Servers never share console sessions.
 */
class ConsoleSessionStore(private val logsDir: File) {
    private val sessionsDir: File get() = File(logsDir, "sessions")
    private val indexFile: File get() = File(sessionsDir, "sessions.json")

    fun sessionLogFile(sessionId: String): File {
        val safe = sessionId.replace(Regex("[^A-Za-z0-9._-]"), "_")
        return File(sessionsDir, "$safe.log")
    }

    fun listSessions(): List<ConsoleSessionMeta> {
        if (!indexFile.isFile) {
            // Migrate a legacy latest.log into a read-only view if present
            val legacy = File(logsDir, "latest.log")
            if (legacy.isFile && legacy.length() > 0L) {
                return listOf(
                    ConsoleSessionMeta(
                        id = LEGACY_SESSION_ID,
                        startedAtMillis = legacy.lastModified(),
                        endedAtMillis = legacy.lastModified(),
                        statusSummary = "Previous log",
                        lineCount = runCatching { legacy.readLines().size }.getOrDefault(0),
                    ),
                )
            }
            return emptyList()
        }
        return runCatching {
            val arr = JSONArray(indexFile.readText(Charsets.UTF_8))
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id").trim()
                    if (id.isEmpty()) continue
                    if (!sessionLogFile(id).isFile) continue
                    add(
                        ConsoleSessionMeta(
                            id = id,
                            startedAtMillis = obj.optLong("startedAt", 0L),
                            endedAtMillis = if (obj.has("endedAt") && !obj.isNull("endedAt")) obj.optLong("endedAt") else null,
                            exitCode = if (obj.has("exitCode") && !obj.isNull("exitCode")) obj.optInt("exitCode") else null,
                            statusSummary = obj.optString("statusSummary").takeIf { it.isNotBlank() },
                            lineCount = obj.optInt("lineCount", 0),
                        ),
                    )
                }
            }.sortedByDescending { it.startedAtMillis }
        }.getOrDefault(emptyList())
    }

    fun readSessionLines(sessionId: String, maxLines: Int = 600): List<ConsoleLine> {
        val file = if (sessionId == LEGACY_SESSION_ID) {
            File(logsDir, "latest.log")
        } else {
            sessionLogFile(sessionId)
        }
        if (!file.isFile) return emptyList()
        return runCatching {
            file.readLines(Charsets.UTF_8).takeLast(maxLines).map(::parseStoredLine)
        }.getOrDefault(emptyList())
    }

    fun startSession(startedAtMillis: Long = System.currentTimeMillis()): ActiveSessionWriter {
        sessionsDir.mkdirs()
        logsDir.mkdirs()
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(startedAtMillis))
        val suffix = UUID.randomUUID().toString().substring(0, 6)
        val sessionId = "$stamp-$suffix"
        val logFile = sessionLogFile(sessionId)
        val latestFile = File(logsDir, "latest.log")

        val meta = ConsoleSessionMeta(
            id = sessionId,
            startedAtMillis = startedAtMillis,
            endedAtMillis = null,
            exitCode = null,
            statusSummary = "Running",
            lineCount = 0,
        )

        val existing = listSessions().filterNot { it.id == LEGACY_SESSION_ID || it.id == sessionId }
        val kept = (listOf(meta) + existing).take(MAX_SESSIONS_PER_SERVER)
        val keptIds = kept.map { it.id }.toSet()

        // Prune old session log files beyond retention limit
        sessionsDir.listFiles()
            ?.filter { it.isFile && it.extension == "log" && it.nameWithoutExtension !in keptIds }
            ?.forEach { it.delete() }

        writeIndex(kept)
        return ActiveSessionWriter(this, sessionId, startedAtMillis, logFile, latestFile)
    }

    fun deleteSession(sessionId: String): Boolean {
        if (sessionId == LEGACY_SESSION_ID) {
            return File(logsDir, "latest.log").delete()
        }
        val deleted = sessionLogFile(sessionId).delete()
        val remaining = listSessions().filterNot { it.id == sessionId || it.id == LEGACY_SESSION_ID }
        writeIndex(remaining)
        return deleted
    }

    fun clearAllSessions() {
        sessionsDir.listFiles()?.forEach { it.delete() }
        File(logsDir, "latest.log").delete()
    }

    internal fun updateSessionMetadata(updated: ConsoleSessionMeta) {
        val current = listSessions().filterNot { it.id == LEGACY_SESSION_ID }
        val replaced = if (current.any { it.id == updated.id }) {
            current.map { if (it.id == updated.id) updated else it }
        } else {
            listOf(updated) + current
        }
        writeIndex(replaced.take(MAX_SESSIONS_PER_SERVER))
    }

    private fun writeIndex(sessions: List<ConsoleSessionMeta>) {
        sessionsDir.mkdirs()
        val arr = JSONArray()
        sessions.forEach { s ->
            val obj = JSONObject()
                .put("id", s.id)
                .put("startedAt", s.startedAtMillis)
                .put("lineCount", s.lineCount)
            s.endedAtMillis?.let { obj.put("endedAt", it) }
            s.exitCode?.let { obj.put("exitCode", it) }
            s.statusSummary?.let { obj.put("statusSummary", it) }
            arr.put(obj)
        }
        val tmp = File(sessionsDir, "${indexFile.name}.tmp")
        tmp.writeText(arr.toString(2), Charsets.UTF_8)
        if (!tmp.renameTo(indexFile)) {
            tmp.copyTo(indexFile, overwrite = true)
            tmp.delete()
        }
    }

    class ActiveSessionWriter(
        private val store: ConsoleSessionStore,
        val sessionId: String,
        private val startedAtMillis: Long,
        sessionFile: File,
        latestFile: File,
    ) : Closeable {
        private val sessionWriter: PrintWriter? = runCatching {
            PrintWriter(FileWriter(sessionFile, false), true)
        }.getOrNull()
        private val latestWriter: PrintWriter? = runCatching {
            PrintWriter(FileWriter(latestFile, false), true)
        }.getOrNull()

        @Volatile
        private var lineCount = 0

        @Volatile
        private var finalized = false

        fun writeLine(entry: ConsoleLine) {
            val formatted = "[${entry.timestamp}]${if (entry.isError) " [ERR]" else ""} ${entry.text}"
            sessionWriter?.println(formatted)
            sessionWriter?.flush()
            latestWriter?.println(formatted)
            latestWriter?.flush()
            lineCount++
        }

        fun finish(exitCode: Int?, summary: String?) {
            if (finalized) return
            finalized = true
            runCatching { sessionWriter?.close() }
            runCatching { latestWriter?.close() }
            runCatching {
                store.updateSessionMetadata(
                    ConsoleSessionMeta(
                        id = sessionId,
                        startedAtMillis = startedAtMillis,
                        endedAtMillis = System.currentTimeMillis(),
                        exitCode = exitCode,
                        statusSummary = summary,
                        lineCount = lineCount,
                    ),
                )
            }
        }

        override fun close() {
            finish(exitCode = null, summary = "Ended")
        }
    }

    companion object {
        const val LEGACY_SESSION_ID = "legacy-latest"
        const val MAX_SESSIONS_PER_SERVER = 25

        private val LINE_PREFIX_REGEX = Regex("""^\[(\d{2}:\d{2}:\d{2})\]\s*(\[ERR\]\s*)?(.*)$""")

        fun parseStoredLine(raw: String): ConsoleLine {
            val match = LINE_PREFIX_REGEX.matchEntire(raw)
            return if (match != null) {
                ConsoleLine(
                    timestamp = match.groupValues[1],
                    text = match.groupValues[3],
                    isError = match.groupValues[2].isNotEmpty(),
                )
            } else {
                ConsoleLine(
                    timestamp = "",
                    text = raw,
                    isError = raw.contains("[ERR]"),
                )
            }
        }
    }
}
