package com.tml.pockethoster.domain

import java.util.Locale

/**
 * One entry of a mod's `modReferences` or `weakReferences` build property, as tModLoader writes
 * it into the `.tmod` Info entry: `Name` or `Name@1.2.3` (BuildProperties.ModReference).
 */
data class ModReference(val name: String, val minVersion: String?) {
    override fun toString(): String = if (minVersion == null) name else "$name@$minVersion"

    companion object {
        /** Parses `Name` or `Name@version`; null for a blank or malformed spec (two '@'). */
        fun parse(spec: String): ModReference? {
            val parts = spec.split('@')
            val name = parts[0].trim()
            if (name.isEmpty() || parts.size > 2) return null
            val version = parts.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
            return ModReference(name, version)
        }
    }
}

/** What the dependency check needs to know about one installed `.tmod`. */
data class InstalledModInfo(
    val name: String,
    val version: String,
    val enabled: Boolean,
    val displayName: String = name,
    /** Raw `modReferences` (required). */
    val modReferences: List<String> = emptyList(),
    /** Raw `weakReferences` (optional; never block a start). */
    val weakReferences: List<String> = emptyList(),
)

enum class MissingReason { NOT_INSTALLED, DISABLED, TOO_OLD }

/** An enabled mod ([mod]) whose required [dependency] tModLoader would refuse to load it without. */
data class MissingDependency(
    val mod: String,
    val modDisplayName: String,
    val dependency: String,
    val requiredVersion: String?,
    /** The installed version of the dependency, when there is one. */
    val installedVersion: String?,
    val reason: MissingReason,
    /** The dependency's own name as installed (its case), when installed. */
    val installedName: String? = null,
)

/** An enabled mod's optional (weak) reference that is not installed and enabled: information only. */
data class OptionalDependencyNote(val mod: String, val dependency: String)

data class DependencyReport(
    val missing: List<MissingDependency>,
    val optional: List<OptionalDependencyNote> = emptyList(),
) {
    val hasMissing: Boolean get() = missing.isNotEmpty()

    /** Missing dependencies of the mod named [modName] (case-insensitive). */
    fun forMod(modName: String): List<MissingDependency> =
        missing.filter { it.mod.equals(modName, ignoreCase = true) }

    /** Installed-but-disabled dependencies the dialog's "Enable" button can turn on. */
    val enableable: List<String>
        get() = missing.filter { it.reason == MissingReason.DISABLED }
            .mapNotNull { it.installedName ?: it.dependency }
            .distinctBy { it.lowercase(Locale.US) }

    /** Not installed (or too old) dependencies, for "Find on Workshop". */
    val toFind: List<String>
        get() = missing.filter { it.reason != MissingReason.DISABLED }
            .map { it.dependency }
            .distinctBy { it.lowercase(Locale.US) }

    companion object {
        val EMPTY = DependencyReport(emptyList())
    }
}

/**
 * Pure check of the mods enabled for one server, matching what tModLoader's mod loader enforces
 * (ModOrganizer.EnsureDependenciesExist / EnsureTargetVersionsMet): every `modReferences` entry
 * of an enabled mod must be loaded too, and at least the version after '@'. `weakReferences` are
 * optional and only reported as notes. Each mod is checked one level deep against the installed
 * set, so reference cycles are harmless.
 */
object ModDependencyResolver {
    fun check(mods: List<InstalledModInfo>): DependencyReport {
        // Several files may carry the same mod; the newest version wins, and it counts as enabled
        // when any copy is (enabled.json lists names, not files).
        val byName = linkedMapOf<String, InstalledModInfo>()
        mods.forEach { mod ->
            val key = mod.name.lowercase(Locale.US)
            val prev = byName[key]
            byName[key] = when {
                prev == null -> mod
                versionAtLeast(mod.version, prev.version) -> mod.copy(enabled = mod.enabled || prev.enabled)
                else -> prev.copy(enabled = mod.enabled || prev.enabled)
            }
        }

        val missing = mutableListOf<MissingDependency>()
        val optional = mutableListOf<OptionalDependencyNote>()
        byName.values.filter { it.enabled }.sortedBy { it.name.lowercase(Locale.US) }.forEach { mod ->
            val seen = mutableSetOf<String>()
            mod.modReferences.mapNotNull(ModReference::parse).forEach refs@{ ref ->
                if (ref.name.equals(mod.name, ignoreCase = true)) return@refs
                if (!seen.add(ref.name.lowercase(Locale.US))) return@refs
                val dep = byName[ref.name.lowercase(Locale.US)]
                val reason = when {
                    dep == null -> MissingReason.NOT_INSTALLED
                    ref.minVersion != null && !versionAtLeast(dep.version, ref.minVersion) -> MissingReason.TOO_OLD
                    !dep.enabled -> MissingReason.DISABLED
                    else -> null
                } ?: return@refs
                missing += MissingDependency(
                    mod = mod.name,
                    modDisplayName = mod.displayName,
                    dependency = dep?.name ?: ref.name,
                    requiredVersion = ref.minVersion,
                    installedVersion = dep?.version,
                    reason = reason,
                    installedName = dep?.name,
                )
            }
            mod.weakReferences.mapNotNull(ModReference::parse).forEach { ref ->
                val dep = byName[ref.name.lowercase(Locale.US)]
                if (dep == null || !dep.enabled) optional += OptionalDependencyNote(mod.name, ref.name)
            }
        }
        return DependencyReport(missing, optional)
    }

    /**
     * True when [actual] >= [required], comparing dot-separated numeric parts (missing parts are
     * 0), like System.Version for the versions tModLoader writes.
     */
    fun versionAtLeast(actual: String, required: String): Boolean {
        if (required.isBlank()) return true
        val left = actual.split('.').map { it.trim().toIntOrNull() ?: 0 }
        val right = required.split('.').map { it.trim().toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(left.size, right.size)) {
            val diff = left.getOrElse(i) { 0 }.compareTo(right.getOrElse(i) { 0 })
            if (diff != 0) return diff > 0
        }
        return true
    }

    /** One readable line per problem, for the Console: "CalamityMod → Luminance (not installed)". */
    fun describe(item: MissingDependency): String {
        val why = when (item.reason) {
            MissingReason.NOT_INSTALLED -> "not installed"
            MissingReason.DISABLED -> "installed but disabled"
            MissingReason.TOO_OLD -> "too old: ${item.installedVersion ?: "?"} installed, ${item.requiredVersion ?: "?"} or newer needed"
        }
        val need = if (item.reason != MissingReason.TOO_OLD && item.requiredVersion != null) " ${item.requiredVersion}+" else ""
        return "${item.mod} → ${item.dependency}$need ($why)"
    }

    /** The Console line printed when the user starts anyway. */
    fun consoleWarning(report: DependencyReport, prefix: String): String =
        "$prefix Starting anyway with missing mod dependencies: " +
            report.missing.joinToString("; ") { describe(it) } +
            ". tModLoader may refuse to load these mods."
}
