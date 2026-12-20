package com.tml.pockethoster.install

import java.io.File
import java.io.IOException

/**
 * The official Terraria dedicated server package from terraria.org, reduced to the few files
 * that run on ARM64 under the distribution's Mono.
 *
 * Each `terraria-server-<digits>.zip` holds `<digits>/Linux/`, `<digits>/Mac/` and
 * `<digits>/Windows/`. Of the Linux folder only the managed files are used:
 * `TerrariaServer.exe` (a .NET Framework 4 assembly), `FNA.dll` and, when present,
 * `FNA.dll.config`, `OpenNAT.dll` (1.4.6 and later) and `TerrariaServer.exe.config` (no package
 * checked so far has one). Everything else there is either x86-64 native code
 * (`TerrariaServer.bin.x86_64`, `lib64/`) or a bundled copy of Mono's class libraries
 * (`System.dll`, `mscorlib.dll`, …) that does not match the distribution's Mono and must not be
 * visible next to TerrariaServer.exe.
 *
 * Only those entries are downloaded, with HTTP range requests (see [RangedZipReader]): about
 * 5.4 MB (1.4.2.3) to 7.9 MB (1.4.6.2) instead of 42–57 MB. Nothing from Terraria is bundled with
 * the app; it is always fetched from terraria.org.
 */
object TerrariaServerPackage {
    const val DOWNLOAD = "https://terraria.org/api/download/pc-dedicated-server/"
    const val ENTRY_EXE = "TerrariaServer.exe"

    /** Without these the server cannot start. */
    val REQUIRED_FILES = listOf(ENTRY_EXE, "FNA.dll")

    /** Copied when the package has them. */
    val OPTIONAL_FILES = listOf("TerrariaServer.exe.config", "FNA.dll.config", "OpenNAT.dll")

    val FILES: List<String> = REQUIRED_FILES + OPTIONAL_FILES

    /**
     * Versions terraria.org serves at the URL pattern below, newest first (each answered a range
     * request and lists Linux/TerrariaServer.exe and Linux/FNA.dll; checked 2026-12-20).
     * terraria.org's own list (api/get/dedicated-servers-names) names only the newest one.
     * 1.1.2 (404) and 1.0.6.1 (Windows only) are not offered.
     */
    val KNOWN_VERSIONS: List<String> = listOf(
        "1.4.6.2", "1.4.6.1", "1.4.6",
        "1.4.5.8", "1.4.5.7", "1.4.5.6", "1.4.5.5", "1.4.5.4", "1.4.5.3", "1.4.5.2", "1.4.5.1", "1.4.5.0",
        "1.4.4.9", "1.4.4.8.1", "1.4.4.8", "1.4.4.7", "1.4.4.6", "1.4.4.5", "1.4.4.4", "1.4.4.3", "1.4.4.2", "1.4.4.1", "1.4.4",
        "1.4.3.6", "1.4.3.5", "1.4.3.4", "1.4.3.3", "1.4.3.2", "1.4.3.1", "1.4.3",
        "1.4.2.3",
    )

    private val VERSION = Regex("""\d+(\.\d+)+""")
    private val FILE_NAME = Regex("""^terraria-server-(\d{3,6})\.zip$""")

    /** "1.4.4.8.1" → "14481": the digits terraria.org uses in file and folder names. */
    fun digits(version: String): String {
        require(VERSION.matches(version) && version.split('.').all { it.length == 1 }) { "Unexpected Terraria version $version" }
        return version.replace(".", "")
    }

    /** "14481" → "1.4.4.8.1" (every Terraria version part so far is one digit). */
    fun versionOfDigits(digits: String): String = digits.toCharArray().joinToString(".")

    /** "terraria-server-1462.zip" → "1.4.6.2", or null for any other name. */
    fun versionOfFileName(name: String): String? = FILE_NAME.matchEntire(name)?.groupValues?.get(1)?.let(::versionOfDigits)

    fun fileName(version: String): String = "terraria-server-${digits(version)}.zip"

    fun url(version: String): String = DOWNLOAD + fileName(version)

    /** The zip entries to fetch for [version], by file name. Throws when a required file is missing. */
    fun select(version: String, entries: List<ZipCentralEntry>): Map<String, ZipCentralEntry> {
        val folder = "${digits(version)}/Linux/"
        val byName = entries.filter { !it.isDirectory }.associateBy { it.name }
        val picked = LinkedHashMap<String, ZipCentralEntry>()
        for (file in FILES) {
            val exact = byName["$folder$file"]
            // Fall back to any single "<top>/Linux/<file>" in case the top folder is named differently.
            val entry = exact ?: entries.filter { e ->
                val parts = e.name.split('/')
                parts.size == 3 && parts[1] == "Linux" && parts[2] == file
            }.singleOrNull()
            if (entry != null) picked[file] = entry
        }
        val missing = REQUIRED_FILES.filter { it !in picked }
        if (missing.isNotEmpty()) {
            throw IOException("The Terraria $version package has no Linux/${missing.joinToString(", Linux/")}")
        }
        return picked
    }

    data class FetchProgress(val bytesDone: Long, val bytesTotal: Long, val file: String?)

    /**
     * Downloads the selected files of [version] from [source] into [destDir] (each written
     * atomically, CRC-32 checked). Progress counts compressed bytes actually received out of the
     * compressed size of the selected entries. Returns the names written.
     */
    fun fetch(
        source: RangeSource,
        version: String,
        destDir: File,
        control: JobControl,
        onProgress: (FetchProgress) -> Unit,
    ): List<String> {
        val reader = RangedZipReader(source)
        control.throwIfStopped()
        val selected = select(version, reader.entries())
        val total = selected.values.sumOf { it.compressedSize }
        var done = 0L
        onProgress(FetchProgress(0, total, null))
        if (!destDir.isDirectory && !destDir.mkdirs()) throw IOException("Could not create ${destDir.name}")
        for ((name, entry) in selected) {
            control.throwIfStopped()
            reader.extract(entry, File(destDir, name), control) { n ->
                done += n
                onProgress(FetchProgress(done, total, name))
            }
        }
        onProgress(FetchProgress(total, total, null))
        return selected.keys.toList()
    }
}
