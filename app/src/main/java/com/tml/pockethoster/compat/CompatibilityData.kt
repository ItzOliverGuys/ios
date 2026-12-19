package com.tml.pockethoster.compat

import com.tml.pockethoster.install.VersionOrder
import org.json.JSONArray
import org.json.JSONObject

/**
 * How sure we are that a configuration works. VERIFIED means tested on the target device; no
 * data entry may use it until such a test has happened. SUPPORTED means the upstream project
 * documents support (not tested here). [rank] orders them from worst (0) to best.
 */
enum class CompatStatus(val label: String, val rank: Int) {
    VERIFIED("Verified", 4),
    SUPPORTED("Supported", 3),
    UNVERIFIED("Unverified", 2),
    UNKNOWN("Unknown", 1),
    UNSUPPORTED("Unsupported", 0),
    ;

    companion object {
        fun parse(value: String): CompatStatus =
            entries.firstOrNull { it.label.equals(value, ignoreCase = true) }
                ?: throw IllegalArgumentException("Unknown compatibility status: $value")

        fun worst(statuses: Iterable<CompatStatus>): CompatStatus = statuses.minByOrNull { it.rank } ?: UNKNOWN
    }
}

enum class RuntimeType(val key: String, val label: String) {
    DOTNET("dotnet", ".NET"),
    MONO("mono", "Mono"),
    MONO_BUNDLED("mono-bundled", "Bundled Mono (x86-64)"),
    ;

    companion object {
        fun parse(value: String): RuntimeType =
            entries.firstOrNull { it.key == value } ?: throw IllegalArgumentException("Unknown runtime type: $value")
    }
}

/** A native library (or package) a configuration needs, and the CPU architectures it ships for. */
data class NativeDependency(val name: String, val archs: List<String>, val note: String)

/**
 * One researched fact: a range of versions of a server software, run with one runtime, and how
 * compatible that is. Versions in [versionMin]..[versionMax] (inclusive) are covered; the ones in
 * [checkedVersions] were actually read, the rest are assumed to match their neighbours.
 */
data class CompatEntry(
    val id: String,
    val softwareId: String,
    val versionMin: String,
    val versionMax: String,
    val checkedVersions: List<String>,
    val runtimeType: RuntimeType,
    val runtimeVersion: String,
    val runtimeDetail: String,
    /** Linux environment id (as in ComponentId.id) to its status for this entry. */
    val distros: Map<String, CompatStatus>,
    val supportedArchs: List<String>,
    val nativeDependencies: List<NativeDependency>,
    /** Only set when a minimum was verified; null means nobody knows. */
    val minMemoryMb: Int?,
    val status: CompatStatus,
    val reason: String,
    val sources: List<String>,
    /** The date the sources were researched (read), not a test date. */
    val lastVerified: String,
) {
    fun covers(version: String): Boolean =
        VersionOrder.compare(version, versionMin) >= 0 && VersionOrder.compare(version, versionMax) <= 0
}

/** Facts about a runtime itself: support phase, end of support, whether the app can install it. */
data class RuntimeInfo(
    val runtimeType: RuntimeType,
    val runtimeVersion: String,
    val supportPhase: String?,
    val eolDate: String?,
    val installableInApp: Boolean,
    val note: String,
    val sources: List<String>,
    val lastVerified: String,
)

/** What one Linux environment's base root filesystem holds for the runtimes. */
data class DistroProfile(
    val distroId: String,
    val displayName: String,
    val dotnet8Status: CompatStatus,
    val dotnet8Note: String,
    val presentPackages: List<String>,
    val missingDotnetPackages: List<String>,
    val monoPackage: String?,
    val sources: List<String>,
    val lastVerified: String,
)

data class VersionMatching(val note: String, val sources: List<String>)

data class CompatibilityData(
    val schemaVersion: Int,
    val researchedOn: String,
    val dateMeaning: String,
    val runtimes: List<RuntimeInfo>,
    val distros: List<DistroProfile>,
    val entries: List<CompatEntry>,
    val versionMatching: Map<String, VersionMatching>,
) {
    fun entriesFor(softwareId: String, version: String): List<CompatEntry> =
        entries.filter { it.softwareId == softwareId && it.covers(version) }

    fun distro(id: String): DistroProfile? = distros.firstOrNull { it.distroId == id }

    fun runtime(type: RuntimeType, version: String): RuntimeInfo? =
        runtimes.firstOrNull { it.runtimeType == type && it.runtimeVersion == version }
}

/** Reads the compatibility JSON (app/src/main/assets/compat/compatibility.json). */
object CompatibilityDataParser {
    const val ASSET_PATH = "compat/compatibility.json"

    fun parse(json: String): CompatibilityData {
        val root = JSONObject(json)
        return CompatibilityData(
            schemaVersion = root.getInt("schemaVersion"),
            researchedOn = root.getString("researchedOn"),
            dateMeaning = root.getString("dateMeaning"),
            runtimes = root.getJSONArray("runtimes").objects().map { o ->
                RuntimeInfo(
                    runtimeType = RuntimeType.parse(o.getString("runtimeType")),
                    runtimeVersion = o.getString("runtimeVersion"),
                    supportPhase = o.optStringOrNull("supportPhase"),
                    eolDate = o.optStringOrNull("eolDate"),
                    installableInApp = o.getBoolean("installableInApp"),
                    note = o.getString("note"),
                    sources = o.getJSONArray("sources").strings(),
                    lastVerified = o.getString("lastVerified"),
                )
            },
            distros = root.getJSONArray("distros").objects().map { o ->
                DistroProfile(
                    distroId = o.getString("distroId"),
                    displayName = o.getString("displayName"),
                    dotnet8Status = CompatStatus.parse(o.getString("dotnet8Status")),
                    dotnet8Note = o.getString("dotnet8Note"),
                    presentPackages = o.getJSONArray("presentPackages").strings(),
                    missingDotnetPackages = o.getJSONArray("missingDotnetPackages").strings(),
                    monoPackage = o.optStringOrNull("monoPackage"),
                    sources = o.getJSONArray("sources").strings(),
                    lastVerified = o.getString("lastVerified"),
                )
            },
            entries = root.getJSONArray("entries").objects().map { o ->
                val distros = o.getJSONObject("distros")
                CompatEntry(
                    id = o.getString("id"),
                    softwareId = o.getString("softwareId"),
                    versionMin = o.getString("versionMin"),
                    versionMax = o.getString("versionMax"),
                    checkedVersions = o.getJSONArray("checkedVersions").strings(),
                    runtimeType = RuntimeType.parse(o.getString("runtimeType")),
                    runtimeVersion = o.getString("runtimeVersion"),
                    runtimeDetail = o.getString("runtimeDetail"),
                    distros = distros.keys().asSequence().associateWith { CompatStatus.parse(distros.getString(it)) },
                    supportedArchs = o.getJSONArray("supportedArchs").strings(),
                    nativeDependencies = o.getJSONArray("nativeDependencies").objects().map { d ->
                        NativeDependency(d.getString("name"), d.getJSONArray("archs").strings(), d.getString("note"))
                    },
                    minMemoryMb = if (o.isNull("minMemoryMb")) null else o.getInt("minMemoryMb"),
                    status = CompatStatus.parse(o.getString("status")),
                    reason = o.getString("reason"),
                    sources = o.getJSONArray("sources").strings(),
                    lastVerified = o.getString("lastVerified"),
                )
            },
            versionMatching = root.optJSONObject("versionMatching")?.let { vm ->
                vm.keys().asSequence().associateWith { key ->
                    val o = vm.getJSONObject(key)
                    VersionMatching(o.getString("note"), o.getJSONArray("sources").strings())
                }
            }.orEmpty(),
        )
    }

    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }

    private fun JSONArray.strings(): List<String> = (0 until length()).map { getString(it) }

    private fun JSONObject.optStringOrNull(key: String): String? =
        if (!has(key) || isNull(key)) null else getString(key)
}
