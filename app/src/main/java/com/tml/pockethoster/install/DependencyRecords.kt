package com.tml.pockethoster.install

import com.tml.pockethoster.linux.DependencyInstallResult
import com.tml.pockethoster.linux.VerificationItem
import java.io.File
import java.util.Properties

/**
 * The install record of a dependency set inside one distribution, written after a dependency
 * job verified it. Whether packages are installed is always re-read from the distribution's dpkg
 * database; the record keeps what only the job measured: the verification results, the packages
 * the job added and their size, and when.
 */
data class DependencyRecord(
    val distro: ComponentId,
    val setId: String,
    val packages: List<String>,
    /** "name version architecture" for each package of the set, as dpkg listed it. */
    val packageVersions: List<String>,
    /** Every package the installing job added (the set's missing packages and their dependencies). */
    val addedPackages: List<String>,
    /** dpkg Installed-Size of [addedPackages]. */
    val addedSizeBytes: Long,
    /** dpkg Installed-Size of the set's own packages. */
    val setSizeBytes: Long,
    val verified: Boolean,
    val items: List<VerificationItem>,
    val verifiedAtMillis: Long,
) {
    val key: String get() = dependencyKey(distro, setId)

    companion object {
        fun from(distro: ComponentId, setId: String, packages: List<String>, result: DependencyInstallResult) = DependencyRecord(
            distro = distro,
            setId = setId,
            packages = packages,
            packageVersions = result.verification.packages.map { "${it.name} ${it.version} ${it.architecture}" },
            addedPackages = result.addedPackages,
            addedSizeBytes = result.addedSizeBytes,
            setSizeBytes = result.verification.installedSizeBytes,
            verified = result.verification.ok,
            items = result.verification.items,
            verifiedAtMillis = result.verification.checkedAtMillis,
        )
    }
}

/** One properties file per record in `installations/dependencies/`, written atomically. */
class DependencyRecordStore(private val layout: InstallLayout) {
    private val dir: File get() = File(layout.filesDir, "installations/dependencies")

    fun save(record: DependencyRecord) {
        val p = Properties().apply {
            setProperty("distro", record.distro.id)
            setProperty("set", record.setId)
            setProperty("packages", record.packages.joinToString(" "))
            setProperty("packageVersions", record.packageVersions.joinToString("\n"))
            setProperty("addedPackages", record.addedPackages.joinToString(" "))
            setProperty("addedSizeBytes", record.addedSizeBytes.toString())
            setProperty("setSizeBytes", record.setSizeBytes.toString())
            setProperty("verified", record.verified.toString())
            setProperty("items", record.items.joinToString("\n") { "${if (it.ok) "ok" else "fail"}\t${it.name}\t${it.detail.replace('\n', ' ')}" })
            setProperty("verifiedAt", record.verifiedAtMillis.toString())
        }
        PropertiesFiles.writeAtomically(file(record.key), p)
    }

    fun load(distro: ComponentId, setId: String): DependencyRecord? = PropertiesFiles.read(file(dependencyKey(distro, setId)))?.let(::parse)

    fun loadAll(): List<DependencyRecord> =
        dir.listFiles { f -> f.isFile && f.name.endsWith(".properties") }?.mapNotNull { PropertiesFiles.read(it)?.let(::parse) }.orEmpty()

    /** Called when a distribution is removed or replaced: its packages went with it. */
    fun deleteForDistro(distro: ComponentId) {
        loadAll().filter { it.distro == distro }.forEach { file(it.key).delete() }
    }

    private fun file(key: String) = File(dir, "${InstallLayout.safeSegment(key.replace(':', '_'))}.properties")

    private fun parse(p: Properties): DependencyRecord? = runCatching {
        fun words(key: String) = p.getProperty(key).orEmpty().split(' ').filter { it.isNotBlank() }
        DependencyRecord(
            distro = ComponentId.fromId(p.getProperty("distro"))!!,
            setId = p.getProperty("set")!!,
            packages = words("packages"),
            packageVersions = p.getProperty("packageVersions").orEmpty().lines().filter { it.isNotBlank() },
            addedPackages = words("addedPackages"),
            addedSizeBytes = p.getProperty("addedSizeBytes")?.toLongOrNull() ?: 0,
            setSizeBytes = p.getProperty("setSizeBytes")?.toLongOrNull() ?: 0,
            verified = p.getProperty("verified").toBoolean(),
            items = p.getProperty("items").orEmpty().lines().filter { it.isNotBlank() }.mapNotNull { line ->
                val parts = line.split('\t')
                if (parts.size < 3) null else VerificationItem(parts[1], parts[0] == "ok", parts.drop(2).joinToString("\t"))
            },
            verifiedAtMillis = p.getProperty("verifiedAt")!!.toLong(),
        )
    }.getOrNull()
}
