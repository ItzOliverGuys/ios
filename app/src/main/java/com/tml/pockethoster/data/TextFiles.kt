package com.tml.pockethoster.data

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.Locale

/** How the Files screen treats a tapped file. */
enum class TextFileKind {
    /** A known text format: opens in the text editor. */
    Text,

    /** No extension: opens in the editor only when it is small and its bytes are valid UTF-8. */
    Sniff,

    /** Anything else (assemblies, worlds, mods, archives, images…): not opened in the editor. */
    Binary,
}

/** The line ending a file used, kept so saving writes the file back the way it was. */
enum class LineEnding(val separator: String) { Lf("\n"), CrLf("\r\n") }

/** How a text file was stored, so a save keeps its line endings and byte order mark. */
data class TextFormat(
    val lineEnding: LineEnding = LineEnding.Lf,
    val hasBom: Boolean = false,
)

/** Text decoded for editing. [text] always uses `\n` line breaks. */
data class DecodedText(val text: String, val format: TextFormat)

/** The outcome of reading a file for the text editor. */
sealed interface TextFileRead {
    data class Loaded(
        val text: String,
        val format: TextFormat,
        val sizeBytes: Long,
        val lastModified: Long?,
    ) : TextFileRead

    /** Bigger than [limitBytes]; nothing past the size check was read. */
    data class TooLarge(val sizeBytes: Long, val limitBytes: Long) : TextFileRead

    /** Not valid UTF-8, or contains NUL bytes: a binary file or a different encoding. */
    data object NotText : TextFileRead
}

/** Text-file detection, size limits and strict UTF-8 handling for the in-app text editor. */
object TextFiles {
    /** Files larger than this are refused by the editor. */
    const val MAX_EDITABLE_BYTES: Long = 2L * 1024 * 1024

    /** Extensionless files larger than this are not sniffed; they are treated as binary. */
    const val MAX_SNIFF_BYTES: Long = 256L * 1024

    private val TEXT_EXTENSIONS = setOf(
        "txt", "json", "xml", "cfg", "config", "ini", "log", "md", "properties", "targets",
        "yml", "yaml", "csv", "cs", "lua", "sh",
        // Other plain-text formats that show up next to servers and mods.
        "toml", "conf", "props", "csproj", "hjson", "tsv",
    )

    /** Lower-case extension of [name], or "" when it has none. A leading dot is not an extension. */
    fun extensionOf(name: String): String {
        val dot = name.lastIndexOf('.')
        if (dot <= 0 || dot == name.length - 1) return ""
        return name.substring(dot + 1).lowercase(Locale.US)
    }

    /** Classifies a file by its name alone. */
    fun kindOf(name: String): TextFileKind {
        val extension = extensionOf(name)
        return when {
            extension.isEmpty() -> TextFileKind.Sniff
            extension in TEXT_EXTENSIONS -> TextFileKind.Text
            else -> TextFileKind.Binary
        }
    }

    /**
     * Whether a file of [sizeBytes] may be opened in the editor. Unknown sizes are allowed here
     * and checked again while reading.
     */
    fun fitsEditor(sizeBytes: Long?): Boolean = sizeBytes == null || sizeBytes <= MAX_EDITABLE_BYTES

    /** Whether an extensionless file is small enough to be sniffed for text. */
    fun canSniff(sizeBytes: Long?): Boolean = sizeBytes == null || sizeBytes <= MAX_SNIFF_BYTES

    /**
     * Decodes [bytes] as strict UTF-8. Returns null when they are not valid UTF-8 or contain a
     * NUL byte (binary data that happens to decode). A UTF-8 byte order mark is dropped and
     * remembered; `\r\n` line breaks become `\n` and are remembered when the file used them.
     */
    fun decodeUtf8(bytes: ByteArray): DecodedText? {
        if (bytes.any { it == 0.toByte() }) return null
        val hasBom = bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()
        val offset = if (hasBom) 3 else 0
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val raw = try {
            decoder.decode(ByteBuffer.wrap(bytes, offset, bytes.size - offset)).toString()
        } catch (_: CharacterCodingException) {
            return null
        }
        val crlf = raw.contains("\r\n")
        val text = if (crlf) raw.replace("\r\n", "\n") else raw
        return DecodedText(text, TextFormat(if (crlf) LineEnding.CrLf else LineEnding.Lf, hasBom))
    }

    /** Whether [bytes] would open in the editor as text. */
    fun isUtf8Text(bytes: ByteArray): Boolean = decodeUtf8(bytes) != null

    /** Encodes editor [text] back to bytes in [format]: same line endings and byte order mark. */
    fun encode(text: String, format: TextFormat): ByteArray {
        val normalized = text.replace("\r\n", "\n")
        val withEndings = if (format.lineEnding == LineEnding.CrLf) {
            normalized.replace("\n", "\r\n")
        } else {
            normalized
        }
        val body = withEndings.toByteArray(Charsets.UTF_8)
        if (!format.hasBom) return body
        return byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + body
    }

    /** Name of the temporary file a save writes before it replaces [name]. */
    fun tempNameFor(name: String): String {
        val candidate = ".$name.tmp"
        return if (candidate.toByteArray(Charsets.UTF_8).size <= 255) candidate else ".edit.tmp"
    }

    /** Start offsets of case-insensitive matches of [query] in [text], capped for very common terms. */
    fun findMatches(text: String, query: String, limit: Int = 10_000): List<Int> {
        if (query.isEmpty()) return emptyList()
        val result = ArrayList<Int>()
        var from = 0
        while (result.size < limit) {
            val found = text.indexOf(query, from, ignoreCase = true)
            if (found < 0) break
            result += found
            from = found + query.length.coerceAtLeast(1)
        }
        return result
    }
}
