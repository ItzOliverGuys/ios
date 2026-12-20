package com.tml.pockethoster.install

import org.json.JSONArray
import org.json.JSONObject

/** Versions offered for one component, or why they could not be read. */
data class CatalogEntry(
    val component: ComponentId,
    val artifacts: List<RemoteArtifact>,
    val error: String? = null,
)

interface CatalogSource {
    val component: ComponentId
    fun fetch(http: HttpClient): List<RemoteArtifact>
}

/**
 * Debian 13 (trixie) slim root filesystem for arm64 from the debuerreotype build artifacts the
 * official Docker image is made from. The branch head is pinned to its commit, so the download
 * URL never changes underneath a running job, and the OCI manifest gives the layer's SHA-256.
 */
object DebianSource : CatalogSource {
    override val component = ComponentId.DEBIAN_13
    const val REPO = "debuerreotype/docker-debian-artifacts"
    const val BRANCH = "dist-arm64v8"
    const val SUITE_PATH = "trixie/slim"
    const val PAGE = "https://github.com/$REPO/tree/$BRANCH/$SUITE_PATH"

    override fun fetch(http: HttpClient): List<RemoteArtifact> {
        val branch = http.getText("https://api.github.com/repos/$REPO/branches/$BRANCH", GITHUB_HEADERS)
        val (sha, serial) = parseBranch(branch)
        val base = "https://raw.githubusercontent.com/$REPO/$sha/$SUITE_PATH/"
        val debianVersion = http.getText(base + "rootfs.debian_version").trim()
        val arch = http.getText(base + "rootfs.dpkg-arch").trim()
        val manifest = http.getText(base + "oci/blobs/image-manifest.json")
        return listOf(buildArtifact(base, debianVersion, arch, serial, manifest))
    }

    /** Returns the pinned commit SHA and the build serial (yyyymmdd) from its message, if any. */
    fun parseBranch(json: String): Pair<String, String?> {
        val commit = JSONObject(json).getJSONObject("commit")
        val sha = commit.getString("sha")
        require(sha.matches(Regex("[0-9a-f]{40}"))) { "Unexpected commit id" }
        val message = commit.optJSONObject("commit")?.optString("message").orEmpty()
        val serial = Regex("""\b(\d{8})\b""").find(message)?.groupValues?.get(1)
        return sha to serial
    }

    fun buildArtifact(base: String, debianVersion: String, arch: String, serial: String?, manifestJson: String): RemoteArtifact {
        require(debianVersion.matches(Regex("""\d+(\.\d+)*"""))) { "Unexpected Debian version" }
        val layer = JSONObject(manifestJson).getJSONArray("layers").getJSONObject(0)
        val mediaType = layer.getString("mediaType")
        require(mediaType.endsWith("tar+gzip")) { "Unexpected layer type $mediaType" }
        val digest = layer.getString("digest")
        require(digest.startsWith("sha256:")) { "Unexpected digest" }
        return RemoteArtifact(
            component = component,
            version = if (serial != null) "$debianVersion+$serial" else debianVersion,
            architecture = arch,
            url = base + "oci/blobs/rootfs.tar.gz",
            sizeBytes = layer.getLong("size"),
            checksum = Checksum.parse(ChecksumAlgorithm.SHA256, digest.removePrefix("sha256:")),
            format = ArchiveFormat.TAR_GZ,
            sourceName = "debuerreotype ($BRANCH, $SUITE_PATH)",
            sourcePage = PAGE,
            platformNote = "dpkg architecture: $arch",
            notInstallableReason = if (arch != "arm64") "Upstream root filesystem is $arch, not arm64" else null,
        )
    }
}

/** Ubuntu Base 24.04 for arm64 from cdimage.ubuntu.com, checked against its SHA256SUMS. */
object UbuntuSource : CatalogSource {
    override val component = ComponentId.UBUNTU_24_04
    const val BASE = "https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release/"

    override fun fetch(http: HttpClient): List<RemoteArtifact> {
        val sums = http.getText(BASE + "SHA256SUMS")
        return parseSums(sums).map { it.copy(sizeBytes = http.contentLength(it.url)) }
    }

    /** All arm64 point releases listed in SHA256SUMS, newest first. */
    fun parseSums(text: String): List<RemoteArtifact> {
        val line = Regex("""^([0-9a-f]{64}) [ *]?(ubuntu-base-(24\.04(?:\.\d+)?)-base-arm64\.tar\.gz)$""")
        return text.lineSequence().mapNotNull { line.matchEntire(it.trim()) }.map { m ->
            RemoteArtifact(
                component = component,
                version = m.groupValues[3],
                architecture = "arm64",
                url = BASE + m.groupValues[2],
                sizeBytes = null,
                checksum = Checksum.parse(ChecksumAlgorithm.SHA256, m.groupValues[1]),
                format = ArchiveFormat.TAR_GZ,
                sourceName = "cdimage.ubuntu.com (Ubuntu Base)",
                sourcePage = BASE,
            )
        }.toList().sortedWith { a, b -> VersionOrder.compare(b.version, a.version) }
    }
}

/**
 * .NET runtime (Microsoft.NETCore.App) for linux-arm64 from Microsoft's release metadata, with
 * the SHA-512 it publishes. Only channels tModLoader uses are offered: 8.0 (current tModLoader)
 * and 10.0 (announced for upcoming tModLoader versions).
 */
object DotnetSource : CatalogSource {
    override val component = ComponentId.DOTNET_RUNTIME
    const val INDEX = "https://builds.dotnet.microsoft.com/dotnet/release-metadata/releases-index.json"
    /** tModLoader targets .NET 8, so only the 8.0 channel is offered. */
    const val CHANNEL = "8.0"
    val CHANNELS = listOf(CHANNEL)
    const val RUNTIME_FILE = "dotnet-runtime-linux-arm64.tar.gz"

    override fun fetch(http: HttpClient): List<RemoteArtifact> {
        val channels = parseIndex(http.getText(INDEX))
        return channels.mapNotNull { channel ->
            val artifact = parseChannel(http.getText(channel.releasesJson), channel) ?: return@mapNotNull null
            artifact.copy(sizeBytes = http.contentLength(artifact.url))
        }
    }

    data class Channel(
        val version: String,
        val latestRuntime: String,
        val supportPhase: String,
        val eolDate: String?,
        val releasesJson: String,
    )

    fun parseIndex(json: String): List<Channel> {
        val list = JSONObject(json).getJSONArray("releases-index")
        return (0 until list.length()).map { list.getJSONObject(it) }
            .filter { it.getString("channel-version") in CHANNELS }
            .map {
                Channel(
                    version = it.getString("channel-version"),
                    latestRuntime = it.getString("latest-runtime"),
                    supportPhase = it.optString("support-phase"),
                    eolDate = it.optString("eol-date").ifBlank { null },
                    releasesJson = it.getString("releases.json"),
                )
            }
            .sortedWith { a, b -> VersionOrder.compare(a.version, b.version) }
    }

    fun parseChannel(json: String, channel: Channel): RemoteArtifact? {
        val releases = JSONObject(json).getJSONArray("releases")
        for (i in 0 until releases.length()) {
            val release = releases.getJSONObject(i)
            val runtime = release.optJSONObject("runtime") ?: continue
            if (runtime.optString("version") != channel.latestRuntime) continue
            val files = runtime.getJSONArray("files")
            for (j in 0 until files.length()) {
                val file = files.getJSONObject(j)
                if (file.optString("rid") != "linux-arm64" || file.optString("name") != RUNTIME_FILE) continue
                return RemoteArtifact(
                    component = component,
                    version = channel.latestRuntime,
                    architecture = "arm64",
                    url = file.getString("url"),
                    sizeBytes = null,
                    checksum = Checksum.parse(ChecksumAlgorithm.SHA512, file.getString("hash")),
                    format = ArchiveFormat.TAR_GZ,
                    sourceName = "Microsoft .NET release metadata",
                    sourcePage = channel.releasesJson,
                    publishedAt = release.optString("release-date").ifBlank { null },
                    supportPhase = channel.supportPhase,
                    eolDate = channel.eolDate,
                    channel = channel.version,
                )
            }
        }
        return null
    }
}

/** tModLoader releases from the GitHub API; the asset digest is used when GitHub publishes it. */
object TModLoaderSource : CatalogSource {
    override val component = ComponentId.TMODLOADER_SERVER
    const val RELEASES = "https://api.github.com/repos/tModLoader/tModLoader/releases?per_page=12"

    override fun fetch(http: HttpClient): List<RemoteArtifact> = parseReleases(http.getText(RELEASES, GITHUB_HEADERS))

    fun parseReleases(json: String): List<RemoteArtifact> {
        val releases = JSONArray(json)
        return (0 until releases.length()).map { releases.getJSONObject(it) }
            .filter { !it.optBoolean("draft") }
            .mapNotNull { release ->
                val assets = release.getJSONArray("assets")
                val asset = (0 until assets.length()).map { assets.getJSONObject(it) }
                    .firstOrNull { it.getString("name") == "tModLoader.zip" } ?: return@mapNotNull null
                val digest = asset.optString("digest").takeIf { it.startsWith("sha256:") }
                RemoteArtifact(
                    component = component,
                    version = release.getString("tag_name").removePrefix("v"),
                    architecture = "any (.NET)",
                    url = asset.getString("browser_download_url"),
                    sizeBytes = asset.optLong("size").takeIf { it > 0 },
                    checksum = digest?.let { Checksum.parse(ChecksumAlgorithm.SHA256, it.removePrefix("sha256:")) },
                    format = ArchiveFormat.ZIP,
                    sourceName = "GitHub releases (tModLoader/tModLoader)",
                    sourcePage = release.optString("html_url"),
                    publishedAt = release.optString("published_at").ifBlank { null },
                    prerelease = release.optBoolean("prerelease"),
                    platformNote = "Managed .NET build. Libraries/Native/Linux is x86-64; Libraries/Native/Linux-arm64 exists from 2025.09.2.19 on; Steamworks is linux-x64 only",
                )
            }
    }
}

/**
 * Terraria dedicated server packages from terraria.org. terraria.org's own list names only the
 * newest package, so the versions known to be served ([TerrariaServerPackage.KNOWN_VERSIONS])
 * are offered too. Only the managed Linux files are downloaded, by range, and run with the
 * distribution's Mono; the x86-64 launcher and libraries in the package are never used.
 */
object TerrariaSource : CatalogSource {
    override val component = ComponentId.TERRARIA_SERVER
    const val NAMES = "https://terraria.org/api/get/dedicated-servers-names"
    const val PLATFORM_NOTE =
        "Managed Linux files only (TerrariaServer.exe, FNA.dll and their configs, OpenNAT.dll when present), run with the " +
            "distribution's Mono. The package's TerrariaServer.bin.x86_64 and lib64 are x86-64 and are not downloaded."

    override fun fetch(http: HttpClient): List<RemoteArtifact> {
        // The live list is only a hint for versions newer than the known ones; it may fail.
        val listed = runCatching { parseNames(http.getText(NAMES)) }.getOrDefault(emptyList())
        return merge(listed)
    }

    /** Versions named by terraria.org's list. */
    fun parseNames(json: String): List<String> {
        val names = JSONArray(json)
        return (0 until names.length()).mapNotNull { TerrariaServerPackage.versionOfFileName(names.getString(it)) }.distinct()
    }

    /** Known versions plus any newer one the live list names, newest first. */
    fun merge(listed: List<String>): List<RemoteArtifact> =
        (TerrariaServerPackage.KNOWN_VERSIONS + listed).distinct()
            .sortedWith { a, b -> VersionOrder.compare(b, a) }
            .map(::artifact)

    fun artifact(version: String): RemoteArtifact = RemoteArtifact(
        component = component,
        version = version,
        architecture = "any (Mono)",
        url = TerrariaServerPackage.url(version),
        // The zip's size is not what is downloaded; the real total is read from its central
        // directory when the install starts. Integrity: CRC-32 of every file from the zip.
        sizeBytes = null,
        checksum = null,
        format = ArchiveFormat.ZIP_ENTRIES,
        sourceName = "terraria.org",
        sourcePage = "https://terraria.org/",
        platformNote = PLATFORM_NOTE,
    )
}

internal val GITHUB_HEADERS = mapOf("Accept" to "application/vnd.github+json", "X-GitHub-Api-Version" to "2022-11-28")

/**
 * frp reverse-tunnel client (`frpc`) releases from `fatedier/frp` for Linux ARM64.
 * Runs inside the server's PRoot environment to expose Terraria and tModLoader servers behind
 * carrier-grade NAT via a public `frps` relay.
 */
object FrpSource : CatalogSource {
    override val component = ComponentId.FRP_CLIENT
    const val RELEASES = "https://api.github.com/repos/fatedier/frp/releases?per_page=15"
    private val ASSET_NAME = Regex("""^frp_[^_]+_linux_arm64\.tar\.gz$""")

    override fun fetch(http: HttpClient): List<RemoteArtifact> = parseReleases(http.getText(RELEASES, GITHUB_HEADERS))

    fun parseReleases(json: String): List<RemoteArtifact> {
        val releases = JSONArray(json)
        return (0 until releases.length()).map { releases.getJSONObject(it) }
            .filter { !it.optBoolean("draft") }
            .mapNotNull { release ->
                val assets = release.getJSONArray("assets")
                val asset = (0 until assets.length()).map { assets.getJSONObject(it) }
                    .firstOrNull { ASSET_NAME.matches(it.getString("name")) } ?: return@mapNotNull null
                val digest = asset.optString("digest").takeIf { it.startsWith("sha256:") }
                RemoteArtifact(
                    component = component,
                    version = release.getString("tag_name").removePrefix("v"),
                    architecture = "arm64",
                    url = asset.getString("browser_download_url"),
                    sizeBytes = asset.optLong("size").takeIf { it > 0 },
                    checksum = digest?.let { Checksum.parse(ChecksumAlgorithm.SHA256, it.removePrefix("sha256:")) },
                    format = ArchiveFormat.TAR_GZ,
                    sourceName = "GitHub releases (fatedier/frp)",
                    sourcePage = release.optString("html_url"),
                    publishedAt = release.optString("published_at").ifBlank { null },
                    prerelease = release.optBoolean("prerelease"),
                    platformNote = "Static Linux ARM64 frpc binary, run inside PRoot alongside Terraria or tModLoader.",
                )
            }
    }
}

object Catalog {
    val sources: List<CatalogSource> = listOf(DebianSource, UbuntuSource, DotnetSource, TerrariaSource, TModLoaderSource, FrpSource)

    fun fetchAll(http: HttpClient, sourceList: List<CatalogSource> = sources): List<CatalogEntry> =
        sourceList.map { source ->
            try {
                CatalogEntry(source.component, source.fetch(http))
            } catch (e: Exception) {
                CatalogEntry(source.component, emptyList(), e.message ?: e.javaClass.simpleName)
            }
        }
}

/** Numeric-aware version order: 24.04.10 > 24.04.9, 13.8+20261123 > 13.8+20261101. */
object VersionOrder : Comparator<String> {
    override fun compare(a: String, b: String): Int {
        val pa = a.split('.', '+', '-')
        val pb = b.split('.', '+', '-')
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val x = pa.getOrNull(i) ?: return -1
            val y = pb.getOrNull(i) ?: return 1
            val nx = x.toLongOrNull()
            val ny = y.toLongOrNull()
            val c = if (nx != null && ny != null) nx.compareTo(ny) else x.compareTo(y)
            if (c != 0) return c
        }
        return 0
    }
}
