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
    const val DOWNLOAD = TerrariaServerPackageSpec.DOWNLOAD
    const val ENTRY_EXE = TerrariaServerPackageSpec.ENTRY_EXE

    /** Without these the server cannot start. */
    val REQUIRED_FILES: List<String> get() = TerrariaServerPackageSpec.REQUIRED_FILES

    /** Copied when the package has them. */
    val OPTIONAL_FILES: List<String> get() = TerrariaServerPackageSpec.OPTIONAL_FILES

    val FILES: List<String> get() = TerrariaServerPackageSpec.FILES

    /** Versions terraria.org serves, newest first (see [TerrariaServerPackageSpec.KNOWN_VERSIONS]). */
    val KNOWN_VERSIONS: List<String> get() = TerrariaServerPackageSpec.KNOWN_VERSIONS

    /** "1.4.4.8.1" → "14481": the digits terraria.org uses in file and folder names. */
    fun digits(version: String): String = TerrariaServerPackageSpec.digits(version)

    /** "14481" → "1.4.4.8.1" (every Terraria version part so far is one digit). */
    fun versionOfDigits(digits: String): String = TerrariaServerPackageSpec.versionOfDigits(digits)

    /** "terraria-server-1462.zip" → "1.4.6.2", or null for any other name. */
    fun versionOfFileName(name: String): String? = TerrariaServerPackageSpec.versionOfFileName(name)

    fun fileName(version: String): String = TerrariaServerPackageSpec.fileName(version)

    fun url(version: String): String = TerrariaServerPackageSpec.url(version)

    /** The zip entries to fetch for [version], by file name. Throws when a required file is missing. */
    fun select(version: String, entries: List<ZipCentralEntry>): Map<String, ZipCentralEntry> {
        val picked = TerrariaServerPackageSpec.pick(version, entries)
        val missing = TerrariaServerPackageSpec.missingRequired(picked)
        if (missing.isNotEmpty()) throw IOException(TerrariaServerPackageSpec.missingMessage(version, missing))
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
