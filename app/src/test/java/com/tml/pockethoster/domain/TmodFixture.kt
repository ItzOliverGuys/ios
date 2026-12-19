package com.tml.pockethoster.domain

import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.Deflater

/**
 * Builds a synthetic `.tmod` the way tModLoader writes one (TmodFile.Save and
 * BuildProperties.ToBytes, tModLoader `stable`): "TMOD", the tML version string, a 20-byte SHA-1
 * of everything after the data-length field, a 256-byte signature, int32 data length, then mod
 * name, mod version, int32 file count, the file table (path, length, compressed length) and the
 * file bytes. Entries larger than [minCompressSize] are stored raw-deflated, like AddFile does.
 * Strings are .NET BinaryWriter strings (7-bit encoded length + UTF-8); ints are little-endian.
 */
object TmodFixture {
    data class Entry(val path: String, val bytes: ByteArray)

    fun infoBytes(
        version: String,
        modReferences: List<String> = emptyList(),
        weakReferences: List<String> = emptyList(),
        displayName: String = "",
        author: String = "Tester",
        side: ModSide = ModSide.BOTH,
        libraryMod: Boolean = false,
    ): ByteArray = ByteArrayOutputStream().apply {
        // Same tag order as BuildProperties.ToBytes.
        writeList("modReferences", modReferences)
        writeList("weakReferences", weakReferences)
        if (author.isNotEmpty()) { str("author"); str(author) }
        str("version"); str(version)
        if (displayName.isNotEmpty()) { str("displayName"); str(displayName) }
        if (libraryMod) str("libraryMod")
        str("!hideCode")
        if (side != ModSide.BOTH) { str("side"); write(side.code) }
        str("buildVersion"); str("2026.10.3.1")
        str("")
    }.toByteArray()

    fun write(
        dir: File,
        name: String,
        version: String,
        info: ByteArray = infoBytes(version),
        extraEntries: List<Entry> = emptyList(),
        tmlVersion: String = "2026.10.3.1",
        minCompressSize: Int = 64,
        fileName: String = "$name.tmod",
    ): File {
        val entries = extraEntries + Entry("Info", info)
        data class Stored(val path: String, val length: Int, val data: ByteArray)
        val stored = entries.map { e ->
            val packed = if (e.bytes.size > minCompressSize) deflateRaw(e.bytes) else e.bytes
            val use = if (packed.size < e.bytes.size) packed else e.bytes
            Stored(e.path, e.bytes.size, use)
        }
        val payload = ByteArrayOutputStream().apply {
            str(name)
            str(version)
            intLE(stored.size)
            stored.forEach { str(it.path); intLE(it.length); intLE(it.data.size) }
            stored.forEach { write(it.data) }
        }.toByteArray()
        val hash = MessageDigest.getInstance("SHA-1").digest(payload)
        val full = ByteArrayOutputStream().apply {
            write("TMOD".toByteArray(Charsets.US_ASCII))
            str(tmlVersion)
            write(hash)
            write(ByteArray(256))
            intLE(payload.size)
            write(payload)
        }.toByteArray()
        return File(dir, fileName).apply { writeBytes(full) }
    }

    fun deflateRaw(bytes: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.BEST_COMPRESSION, true)
        deflater.setInput(bytes)
        deflater.finish()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (!deflater.finished()) out.write(buf, 0, deflater.deflate(buf))
        deflater.end()
        return out.toByteArray()
    }

    private fun ByteArrayOutputStream.writeList(tag: String, items: List<String>) {
        if (items.isEmpty()) return
        str(tag)
        items.forEach { str(it) }
        str("")
    }

    private fun ByteArrayOutputStream.intLE(v: Int) {
        write(v and 0xFF); write((v ushr 8) and 0xFF); write((v ushr 16) and 0xFF); write((v ushr 24) and 0xFF)
    }

    private fun ByteArrayOutputStream.str(value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        var n = bytes.size
        while (n >= 0x80) { write((n and 0x7F) or 0x80); n = n ushr 7 }
        write(n)
        write(bytes)
    }
}
