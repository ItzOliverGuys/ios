package com.tml.pockethoster.runtime

/**
 * Pure rules for which downloaded Android CoreCLR runtime the app uses.
 *
 * The app is pinned to one runtime per ABI (on arm64 that is .NET 10). Runtimes of any other
 * major version that are already on disk, such as a .NET 11 runtime installed by an older build,
 * are left where they are but never picked.
 */
object CoreClrVersionPolicy {
    private const val STAGING_SUFFIX = ".staging"

    /** The major version of a runtime folder name such as `10.0.16`, or null if it is not one. */
    fun majorOf(version: String): Int? {
        if (version.endsWith(STAGING_SUFFIX)) return null
        return version.substringBefore('.').toIntOrNull()
    }

    /** Compares dotted versions numerically (`10.0.16` > `10.0.9`); pre-release tails sort lower. */
    fun compareVersions(a: String, b: String): Int {
        val (aCore, aPre) = splitPre(a)
        val (bCore, bPre) = splitPre(b)
        val aParts = aCore.split('.').map { it.toIntOrNull() ?: 0 }
        val bParts = bCore.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(aParts.size, bParts.size)) {
            val cmp = (aParts.getOrElse(i) { 0 }).compareTo(bParts.getOrElse(i) { 0 })
            if (cmp != 0) return cmp
        }
        return when {
            aPre == null && bPre == null -> 0
            aPre == null -> 1
            bPre == null -> -1
            else -> aPre.compareTo(bPre)
        }
    }

    private fun splitPre(v: String): Pair<String, String?> {
        val dash = v.indexOf('-')
        return if (dash < 0) v to null else v.substring(0, dash) to v.substring(dash + 1)
    }

    /**
     * From the names of complete runtime folders, picks the one to use: the highest version whose
     * major matches [pinnedVersion]'s major. Other majors are ignored even when newer.
     */
    fun selectRuntimeVersion(completeVersions: Collection<String>, pinnedVersion: String): String? {
        val pinnedMajor = majorOf(pinnedVersion) ?: return null
        return completeVersions
            .filter { majorOf(it) == pinnedMajor }
            .maxWithOrNull(::compareVersions)
    }

    /**
     * Whether an existing folder under the runtime root is cleaned up when [installingVersion] is
     * installed: stale staging folders and other builds of the same major are removed; a runtime of
     * another major (for example .NET 11 when installing .NET 10) is kept.
     */
    fun shouldRemoveOnInstall(existingName: String, installingVersion: String): Boolean {
        if (existingName == installingVersion) return false
        if (existingName.endsWith(STAGING_SUFFIX)) return true
        val existingMajor = majorOf(existingName) ?: return false
        return existingMajor == majorOf(installingVersion)
    }
}
