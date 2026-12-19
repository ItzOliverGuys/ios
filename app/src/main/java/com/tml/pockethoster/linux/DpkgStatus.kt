package com.tml.pockethoster.linux

import java.io.File

/** One package entry of a distribution's dpkg database (var/lib/dpkg/status). */
data class DpkgPackage(
    val name: String,
    val version: String?,
    val architecture: String?,
    /** The three words of the Status field, e.g. "install ok installed". */
    val want: String,
    val flag: String,
    val state: String,
    /** Installed-Size in KiB, as dpkg records it. */
    val installedSizeKib: Long?,
) {
    val installed: Boolean get() = state == "installed"

    /**
     * True for a package an interrupted dpkg run left half done. `dpkg --configure -a` (and, for
     * half-installed ones, a reinstall) repairs these.
     */
    val interrupted: Boolean
        get() = state in INTERRUPTED_STATES || flag == "reinstreq"

    companion object {
        val INTERRUPTED_STATES = setOf("half-installed", "unpacked", "half-configured", "triggers-awaited", "triggers-pending")
    }
}

/**
 * The dpkg database of one installed distribution, read on the Android side straight from
 * `<rootfs>/var/lib/dpkg/status`. Reading needs no PRoot; it is how "installed" is decided for
 * distribution packages, the same way install manifests decide it for downloaded components.
 */
class DpkgDatabase(val packages: Map<String, DpkgPackage>) {
    fun get(name: String): DpkgPackage? = packages[name.substringBefore(':')]

    fun isInstalled(name: String): Boolean = get(name)?.installed == true

    val interrupted: List<DpkgPackage> get() = packages.values.filter { it.interrupted }

    val architectureCounts: Map<String, Int>
        get() = packages.values.filter { it.installed }.groupingBy { it.architecture ?: "?" }.eachCount()

    companion object {
        val EMPTY = DpkgDatabase(emptyMap())

        fun statusFile(rootfs: File): File = File(rootfs, "var/lib/dpkg/status")

        /** Pending updates dpkg journals while it works; non-empty means a run was interrupted. */
        fun updatesDir(rootfs: File): File = File(rootfs, "var/lib/dpkg/updates")

        fun read(rootfs: File): DpkgDatabase {
            val file = statusFile(rootfs)
            if (!file.isFile) return EMPTY
            return parse(file.readText())
        }

        fun hasPendingUpdates(rootfs: File): Boolean =
            updatesDir(rootfs).listFiles()?.any { it.isFile && it.name.all(Char::isDigit) } == true

        fun parse(text: String): DpkgDatabase {
            val result = LinkedHashMap<String, DpkgPackage>()
            text.split(Regex("\\n\\s*\\n")).forEach { stanza ->
                val fields = parseStanza(stanza)
                val name = fields["Package"] ?: return@forEach
                val status = fields["Status"]?.split(Regex("\\s+")).orEmpty()
                if (status.size != 3) return@forEach
                val pkg = DpkgPackage(
                    name = name,
                    version = fields["Version"],
                    architecture = fields["Architecture"],
                    want = status[0],
                    flag = status[1],
                    state = status[2],
                    installedSizeKib = fields["Installed-Size"]?.trim()?.toLongOrNull(),
                )
                // With multiarch, foreign-arch copies share a name; prefer the installed one.
                val existing = result[name]
                if (existing == null || (!existing.installed && pkg.installed)) result[name] = pkg
            }
            return DpkgDatabase(result)
        }

        /** Parses one RFC 822 style stanza; continuation lines are folded into the field. */
        fun parseStanza(stanza: String): Map<String, String> {
            val fields = LinkedHashMap<String, String>()
            var last: String? = null
            stanza.lines().forEach { line ->
                if (line.isEmpty()) return@forEach
                if ((line[0] == ' ' || line[0] == '\t') && last != null) {
                    fields[last!!] = fields[last!!] + "\n" + line.trim()
                    return@forEach
                }
                val colon = line.indexOf(':')
                if (colon <= 0) return@forEach
                val key = line.substring(0, colon)
                fields[key] = line.substring(colon + 1).trim()
                last = key
            }
            return fields
        }
    }
}
