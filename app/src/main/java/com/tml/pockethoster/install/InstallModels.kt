package com.tml.pockethoster.install

/** The groups the Installations screen shows, in order. */
enum class ComponentCategory(val title: String) {
    LINUX_DISTRIBUTION("Linux distributions"),
    DOTNET_RUNTIME(".NET runtimes"),
    TERRARIA("Terraria"),
    TMODLOADER("tModLoader"),
    NETWORKING("Public IP & Tunneling"),
}

/**
 * Every installable thing the app knows about. [versioned] components keep each version in its
 * own folder (several can be installed side by side); the others hold exactly one installed
 * version that an update replaces.
 */
enum class ComponentId(
    val id: String,
    val displayName: String,
    val category: ComponentCategory,
    val versioned: Boolean,
    /** Folder relative to filesDir that holds this component's install(s). */
    val relativeRoot: String,
    /** Rough unpacked-to-download ratio, used only for the free-space estimate before install. */
    val expansionFactor: Double,
) {
    DEBIAN_13("debian-13", "Debian 13 (trixie)", ComponentCategory.LINUX_DISTRIBUTION, false, "linux/distros/debian-13", 3.5),
    UBUNTU_24_04("ubuntu-24.04", "Ubuntu 24.04 LTS", ComponentCategory.LINUX_DISTRIBUTION, false, "linux/distros/ubuntu-24.04", 3.5),
    DOTNET_RUNTIME("dotnet-runtime", ".NET Runtime", ComponentCategory.DOTNET_RUNTIME, true, "runtimes/dotnet", 2.8),
    TERRARIA_SERVER("terraria-server", "Terraria Dedicated Server", ComponentCategory.TERRARIA, true, "software/terraria", 2.5),
    TMODLOADER_SERVER("tmodloader-server", "tModLoader Dedicated Server", ComponentCategory.TMODLOADER, true, "software/tmodloader", 2.6),
    FRP_CLIENT("frpc", "frp Tunnel Client (frpc)", ComponentCategory.NETWORKING, false, "linux/tools/frp", 2.5),
    ;

    companion object {
        fun fromId(id: String?): ComponentId? = entries.firstOrNull { it.id == id }
    }
}

enum class ChecksumAlgorithm(val javaName: String, val label: String) {
    SHA256("SHA-256", "SHA-256"),
    SHA512("SHA-512", "SHA-512"),
}

data class Checksum(val algorithm: ChecksumAlgorithm, val hex: String) {
    init {
        val expectedLength = if (algorithm == ChecksumAlgorithm.SHA256) 64 else 128
        require(hex.length == expectedLength && hex.all { it in '0'..'9' || it in 'a'..'f' }) {
            "Invalid ${algorithm.label} checksum"
        }
    }

    companion object {
        fun parse(algorithm: ChecksumAlgorithm, value: String): Checksum = Checksum(algorithm, value.trim().lowercase())
    }
}

enum class ArchiveFormat(val label: String) {
    TAR_GZ("tar.gz"),
    ZIP("zip"),

    /**
     * Selected files of a zip, fetched with HTTP range requests and checked against the CRC-32
     * the zip lists (Terraria's server package, see [TerrariaServerPackage]).
     */
    ZIP_ENTRIES("files from zip"),
}

/** Why something can or cannot be installed, decided from real metadata and the device. */
sealed class Compatibility {
    /** The download is for Linux ARM64 and the device can run ARM64 code. */
    data object Compatible : Compatibility()

    /** Files can be installed, but nobody has verified it runs on Android ARM64. */
    data class Unverified(val reason: String) : Compatibility()

    /** It must not be offered for install on this device. */
    data class Incompatible(val reason: String) : Compatibility()

    val installable: Boolean get() = this !is Incompatible
}

/**
 * One downloadable version of a component, built only from upstream metadata. Nothing here is
 * invented: a field the source does not publish stays null and the UI says so.
 */
data class RemoteArtifact(
    val component: ComponentId,
    val version: String,
    val architecture: String,
    val url: String,
    val sizeBytes: Long?,
    val checksum: Checksum?,
    val format: ArchiveFormat?,
    val sourceName: String,
    val sourcePage: String,
    val publishedAt: String? = null,
    val prerelease: Boolean = false,
    /** e.g. "active", "maintenance", "eol" for .NET channels. */
    val supportPhase: String? = null,
    val eolDate: String? = null,
    val channel: String? = null,
    /** Upstream platform facts that drive the compatibility decision, e.g. the ELF machine. */
    val platformNote: String? = null,
    /** Set when upstream publishes no usable download for this platform. */
    val notInstallableReason: String? = null,
) {
    val installKey: String get() = installKey(component, version)

    val isEndOfLife: Boolean get() = supportPhase.equals("eol", ignoreCase = true)
}

fun installKey(component: ComponentId, version: String): String =
    if (component.versioned) "${component.id}@$version" else component.id

/** What is actually installed, read from its manifest. Written only after a full install. */
data class InstalledComponent(
    val component: ComponentId,
    val version: String,
    val architecture: String,
    val relativePath: String,
    val sizeBytes: Long,
    val installedAtMillis: Long,
    val sourceUrl: String,
    val checksum: Checksum?,
    val checksumVerified: Boolean,
    /** From tModLoader.runtimeconfig.json after extraction, e.g. "8.0.0". */
    val requiredDotnet: String? = null,
    val channel: String? = null,
    val skippedSpecialFiles: Int = 0,
    /** Hard links stored as copies because the storage refused link(). */
    val hardlinksCopied: Int = 0,
) {
    val installKey: String get() = installKey(component, version)
}
