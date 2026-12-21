package com.tml.pockethoster.domain

import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInput
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.channels.Channels
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream

val MOD_INTERNAL_NAME_REGEX = Regex("""[\p{L}\p{Nl}_][\p{L}\p{Nl}\p{M}\p{Nd}\p{Pc}]{0,127}""")

enum class ModSide(val code: Int) {
    BOTH(0),
    CLIENT(1),
    SERVER(2),
    NO_SYNC(3);

    val isServerRelevant: Boolean
        get() = this != CLIENT

    companion object {
        fun fromCode(code: Int): ModSide = entries.firstOrNull { it.code == code } ?: BOTH
    }
}

/**
 * Metadata extracted directly from a `.tmod` archive's binary header and `Info` entry.
 * Never loads or executes any managed assembly.
 */
data class TmodMetadata(
    val name: String,
    val version: String,
    val loaderVersion: String,
    val title: String,
    val author: String,
    val description: String,
    val dependencies: List<String>,
    val side: ModSide,
    val sizeBytes: Long,
    val optionalDependencies: List<String> = emptyList(),
) {
    val cleanTitle: String
        get() = TerrariaTextCleaner.stripTags(title).ifBlank { name }

    val cleanDescription: String
        get() = TerrariaTextCleaner.stripTags(description)

    /**
     * True when this `.tmod` was built against a pre-1.4.4 tModLoader release (e.g. 0.11.x,
     * 2022.x, or early 2023.01-2023.05), which will fail to load on current 1.4.4 servers.
     */
    val isLegacyLoaderVersion: Boolean
        get() {
            val parts = loaderVersion.trim().split('.')
            val major = parts.getOrNull(0)?.toIntOrNull() ?: return false
            val minor = parts.getOrNull(1)?.toIntOrNull() ?: 0
            return when {
                major < 2023 -> true
                major == 2023 && minor < 6 -> true
                else -> false
            }
        }
}

object TerrariaTextCleaner {
    private val colorTagRegex = Regex("""\[c/[0-9a-fA-F]{1,8}:([^\]]*)\]""")
    private val itemTagRegex = Regex("""\[(?:i|a|g|n)(?:/[^:\]]+)?:[^\]]*\]""")
    private val imgBlockRegex = Regex("""\[img\][^\[]*\[/img\]""", RegexOption.IGNORE_CASE)
    private val listBulletRegex = Regex("""\[\*\]\s*""")
    private val bbCodeRegex = Regex(
        """\[(?:/?(?:b|i|u|s|strike|h1|h2|h3|quote|code|list|olist|spoiler|noparse|hr|table|tr|td|th|url|img|color|size)(?:=[^\]]*)?)\]""",
        RegexOption.IGNORE_CASE,
    )
    private val excessBlankLinesRegex = Regex("""\n{3,}""")

    fun stripTags(raw: String): String {
        if (raw.isEmpty()) return ""
        var text = raw.replace("\r\n", "\n")
        repeat(3) {
            val next = colorTagRegex.replace(text, "$1")
            if (next == text) return@repeat
            text = next
        }
        text = itemTagRegex.replace(text, "")
        text = imgBlockRegex.replace(text, "")
        text = listBulletRegex.replace(text, "• ")
        text = bbCodeRegex.replace(text, "")
        text = excessBlankLinesRegex.replace(text, "\n\n")
        return text.trim()
    }
}

object TmodReader {
    private const val MAX_ICON_BYTES = 512 * 1024
    private const val MAX_INFO_BYTES = 1024 * 1024
    private const val MAX_CACHED_MODS = 512

    private data class CachedMetadata(
        val sizeBytes: Long,
        val lastModified: Long,
        val metadata: TmodMetadata,
    )

    private val metadataCache = ConcurrentHashMap<String, CachedMetadata>()

    /**
     * Reads `.tmod` metadata using an in-memory cache validated by `(length, lastModified)`.
     * Avoids reopening and inflating every `.tmod` binary when switching servers or toggling mods.
     */
    fun readCached(file: File): TmodMetadata {
        val key = file.absolutePath
        val len = file.length()
        val mtime = file.lastModified()
        metadataCache[key]?.let { cached ->
            if (cached.sizeBytes == len && cached.lastModified == mtime) {
                return cached.metadata
            }
        }
        val parsed = read(file, verifyHash = false)
        if (metadataCache.size >= MAX_CACHED_MODS) {
            metadataCache.clear()
        }
        metadataCache[key] = CachedMetadata(len, mtime, parsed)
        return parsed
    }

    fun invalidateCache(file: File) {
        metadataCache.remove(file.absolutePath)
    }

    fun clearCache() {
        metadataCache.clear()
    }

    private val ICON_CANDIDATES = listOf(
        "icon_workshop.png",
        "icon.png",
        "icon_small.png",
        "icon_workshop.webp",
        "icon.webp",
        "icon_small.webp",
        "icon_workshop.gif",
        "icon.gif",
        "icon_small.gif",
    )

    fun read(file: File, verifyHash: Boolean = false): TmodMetadata =
        RandomAccessFile(file, "r").use { input ->
            fun integer(): Int = Integer.reverseBytes(input.readInt())
            fun string(): String = readString(input)

            val magic = ByteArray(4).also(input::readFully)
            require(String(magic, Charsets.US_ASCII) == "TMOD") {
                "Invalid .tmod file header"
            }
            val loader = string()
            require(
                (loader.substringBefore('.').toIntOrNull() ?: 0) >= 1 || loader.startsWith("0.11"),
            ) {
                "Legacy .tmod format ($loader) is not supported"
            }

            val hash = ByteArray(20).also(input::readFully)
            // Skip 256-byte RSA signature
            input.seek(input.filePointer + 256)

            val length = integer()
            val hashStart = input.filePointer
            require(length >= 0 && input.length() - hashStart == length.toLong()) {
                "Corrupt or truncated .tmod archive"
            }

            val name = string()
            require(name.matches(MOD_INTERNAL_NAME_REGEX)) {
                "Invalid internal mod name: $name"
            }
            val version = string()
            val count = integer()
            require(count in 1..100_000) { "Invalid .tmod entry count" }

            data class InfoEntry(val unpacked: Int, val packed: Int, val offset: Long)

            val tableBuffer = object : BufferedInputStream(Channels.newInputStream(input.channel)) {
                val unreadBytes get() = this.count - pos
            }
            val table = DataInputStream(tableBuffer)
            var infoEntry: InfoEntry? = null
            var offset = 0L

            repeat(count) {
                val path = readString(table)
                val unpacked = Integer.reverseBytes(table.readInt())
                val packed = Integer.reverseBytes(table.readInt())
                require(unpacked >= 0 && packed >= 0) { "Invalid .tmod entry size" }
                if (path == "Info") {
                    if (infoEntry != null) throw IOException("Duplicate Info entry in .tmod")
                    infoEntry = InfoEntry(unpacked, packed, offset)
                }
                offset += packed.toLong()
                require(offset <= length.toLong()) { ".tmod file table exceeds payload size" }
            }

            val dataStart = input.filePointer - tableBuffer.unreadBytes
            require(dataStart + offset == input.length()) { ".tmod payload is incomplete" }

            val info = infoEntry ?: throw IOException("Missing Info entry in .tmod")
            require(info.unpacked <= MAX_INFO_BYTES && info.packed <= MAX_INFO_BYTES) {
                ".tmod Info metadata is too large"
            }

            if (verifyHash) {
                input.seek(hashStart)
                val digest = MessageDigest.getInstance("SHA-1")
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
                require(MessageDigest.isEqual(hash, digest.digest())) {
                    ".tmod SHA-1 integrity check failed"
                }
            }

            input.seek(dataStart + info.offset)
            val raw = ByteArray(info.packed).also(input::readFully)
            val bytes = if (info.unpacked == info.packed) {
                raw
            } else {
                inflateRawDeflate(raw, info.unpacked, MAX_INFO_BYTES)
            }

            var title = name
            var author = ""
            var description = ""
            var sideCode = 0
            val deps = mutableListOf<String>()
            val optionalDeps = mutableListOf<String>()
            val textTags = setOf("version", "homepage", "eacPath", "buildVersion", "modSource")
            val flagTags = setOf(
                "noCompile",
                "!playableOnPreview",
                "translationMod",
                "libraryMod",
                "!hideCode",
                "!hideResources",
                "includeSource",
            )

            DataInputStream(ByteArrayInputStream(bytes)).use { reader ->
                fun text() = readString(reader)
                while (true) {
                    val tag = text()
                    if (tag.isEmpty()) break
                    when (tag) {
                        "displayName" -> title = text()
                        "author" -> author = text()
                        "description" -> description = text()
                        "side" -> sideCode = reader.readUnsignedByte()
                        "dllReferences",
                        "modReferences",
                        "weakReferences",
                        "sortBefore",
                        "sortAfter",
                        -> {
                            var entry = text()
                            var items = 0
                            while (entry.isNotEmpty()) {
                                require(++items <= 4096) { "Mod reference list too long" }
                                if (tag == "modReferences") deps.add(entry)
                                if (tag == "weakReferences") optionalDeps.add(entry)
                                entry = text()
                            }
                        }
                        in textTags -> text()
                        in flagTags -> Unit
                        else -> break
                    }
                }
            }

            TmodMetadata(
                name = name,
                version = version,
                loaderVersion = loader,
                title = title,
                author = author,
                description = description,
                dependencies = deps,
                side = ModSide.fromCode(sideCode),
                sizeBytes = file.length(),
                optionalDependencies = optionalDeps,
            )
        }

    fun readIconBytes(file: File): ByteArray? = runCatching {
        RandomAccessFile(file, "r").use { input ->
            fun integer(): Int = Integer.reverseBytes(input.readInt())
            fun string(): String = readString(input)

            val magic = ByteArray(4).also(input::readFully)
            if (String(magic, Charsets.US_ASCII) != "TMOD") return@use null
            string() // loaderVersion
            input.seek(input.filePointer + 20 + 256)
            val dataLength = integer()
            if (dataLength < 0 || input.length() - input.filePointer != dataLength.toLong()) {
                return@use null
            }
            string() // name
            string() // version
            val count = integer()
            if (count !in 1..100_000) return@use null

            data class Entry(val name: String, val size: Int, val packed: Int, val offset: Long)
            val entries = ArrayList<Entry>()
            val tableBuffer = object : BufferedInputStream(Channels.newInputStream(input.channel)) {
                val unreadBytes get() = this.count - pos
            }
            val table = DataInputStream(tableBuffer)
            var offset = 0L
            repeat(count) {
                val name = readString(table)
                val size = Integer.reverseBytes(table.readInt())
                val packed = Integer.reverseBytes(table.readInt())
                if (size < 0 || packed < 0) return@use null
                entries.add(Entry(name, size, packed, offset))
                offset += packed.toLong()
                if (offset > dataLength.toLong()) return@use null
            }

            val dataStart = input.filePointer - tableBuffer.unreadBytes
            if (dataStart + offset != input.length()) return@use null

            val icon = ICON_CANDIDATES.firstNotNullOfOrNull { target ->
                entries.firstOrNull {
                    it.name.equals(target, ignoreCase = true) &&
                        it.size in 1..MAX_ICON_BYTES &&
                        it.packed in 1..MAX_ICON_BYTES
                }
            } ?: return@use null

            if (dataStart + icon.offset + icon.packed > input.length()) return@use null
            input.seek(dataStart + icon.offset)
            val packed = ByteArray(icon.packed).also(input::readFully)
            val bytes = if (icon.size == icon.packed) {
                packed
            } else {
                inflateRawDeflate(packed, icon.size, MAX_ICON_BYTES)
            }
            if (isSupportedImage(bytes)) bytes else null
        }
    }.getOrNull()

    private fun inflateRawDeflate(packed: ByteArray, expectedSize: Int, maxSize: Int): ByteArray =
        InflaterInputStream(ByteArrayInputStream(packed), Inflater(true)).use { stream ->
            val output = ByteArrayOutputStream(minOf(expectedSize, maxSize))
            val buffer = ByteArray(8192)
            while (true) {
                val read = stream.read(buffer)
                if (read < 0) break
                require(output.size() + read <= expectedSize && output.size() + read <= maxSize) {
                    "Decompressed .tmod entry exceeds expected size"
                }
                output.write(buffer, 0, read)
            }
            require(output.size() == expectedSize) {
                "Decompressed .tmod entry size mismatch"
            }
            output.toByteArray()
        }

    private fun readString(input: DataInput): String {
        var size = 0
        var shift = 0
        while (true) {
            val next = input.readUnsignedByte()
            require(shift < 28 || next <= 7) { "Invalid 7-bit encoded string length" }
            size = size or ((next and 127) shl shift)
            if (next and 128 == 0) break
            shift += 7
            require(shift <= 28) { "Invalid 7-bit encoded string length" }
        }
        require(size in 0..262_144) { "String entry too long" }
        return ByteArray(size).also(input::readFully).toString(Charsets.UTF_8)
    }

    private fun isSupportedImage(bytes: ByteArray): Boolean {
        if (bytes.size < 12) return false
        val isPng = bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()
        val isGif = bytes[0] == 0x47.toByte() && bytes[1] == 0x49.toByte() &&
            bytes[2] == 0x46.toByte() && bytes[3] == 0x38.toByte()
        val isWebp = String(bytes, 0, 4, Charsets.US_ASCII) == "RIFF" &&
            String(bytes, 8, 4, Charsets.US_ASCII) == "WEBP"
        return isPng || isGif || isWebp
    }
}
