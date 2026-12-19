package com.tml.pockethoster.data

import com.tml.pockethoster.domain.DependencyReport
import com.tml.pockethoster.domain.InstalledModInfo
import com.tml.pockethoster.domain.MissingDependency
import com.tml.pockethoster.domain.ModDependencyResolver
import com.tml.pockethoster.domain.ModSide
import com.tml.pockethoster.domain.TmodMetadata
import com.tml.pockethoster.domain.TmodReader
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

enum class DependencyState {
    ENABLED,
    INSTALLED_DISABLED,
    OUTDATED,
    MISSING,
}

data class ModDependencyInfo(
    val modId: String,
    val displayTitle: String,
    val requiredVersion: String,
    val installedVersion: String?,
    val optional: Boolean,
    val state: DependencyState,
)

data class InstalledModItem(
    val id: String,
    val fileName: String,
    val file: File,
    val metadata: TmodMetadata?,
    val parseError: String?,
    val enabled: Boolean,
    val sizeBytes: Long,
    val dependencies: List<ModDependencyInfo>,
    val enabledDependents: List<String>,
    val workshopId: String? = null,
    val isPlugin: Boolean = false,
    /**
     * Required dependencies that would stop this (enabled) mod from loading: not installed,
     * disabled, or too old. Empty for disabled mods. From [ModDependencyResolver].
     */
    val startBlockingDeps: List<MissingDependency> = emptyList(),
) {
    val displayName: String
        get() = metadata?.cleanTitle ?: fileName.removeSuffix(".tmod")

    val side: ModSide
        get() = metadata?.side ?: ModSide.BOTH

    val missingRequiredDeps: List<ModDependencyInfo>
        get() = dependencies.filter {
            !it.optional && (it.state == DependencyState.MISSING || it.state == DependencyState.OUTDATED)
        }

    val hasIssues: Boolean
        get() = parseError != null || missingRequiredDeps.isNotEmpty() || startBlockingDeps.isNotEmpty() ||
            (enabled && side == ModSide.CLIENT)
}

data class ModToggleOutcome(
    val succeeded: Boolean,
    val autoChangedIds: List<String> = emptyList(),
    val missingDependencies: Map<String, String> = emptyMap(),
    val errorMessage: String? = null,
)

data class ModPack(
    val name: String,
    val modIds: List<String>,
    val savedAtMillis: Long,
)

/**
 * Manages `.tmod` files, `enabled.json`, dependency resolution, and mod packs
 * inside a server's `SaveData/Mods/` directory.
 */
class ModRepository(private val modsDir: File) {
    private val enabledFile: File get() = File(modsDir, "enabled.json")
    private val packsFile: File get() = File(modsDir, "pockethoster-modpacks.json")
    val memoryStore: ServerModMemoryStore = ServerModMemoryStore(modsDir)

    fun listMods(): List<InstalledModItem> {
        val files = modsDir.listFiles()
            ?.filter { it.isFile && it.extension.equals("tmod", ignoreCase = true) }
            ?.sortedBy { it.name.lowercase(Locale.US) }
            .orEmpty()

        val parsedByFile = files.map { file ->
            file to runCatching { TmodReader.read(file) }
        }

        val validByLower = linkedMapOf<String, TmodMetadata>()
        parsedByFile.forEach { (_, result) ->
            result.getOrNull()?.let { meta ->
                validByLower[meta.name.lowercase(Locale.US)] = meta
            }
        }

        val enabledSetLower = readEnabledIds().map { it.lowercase(Locale.US) }.toSet()
        val memory = memoryStore.load()
        val report = ModDependencyResolver.check(
            validByLower.values.map { it.toDependencyInfo(it.name.lowercase(Locale.US) in enabledSetLower) },
        )

        val dependentsMap = mutableMapOf<String, MutableList<String>>()
        validByLower.values.forEach { meta ->
            if (meta.name.lowercase(Locale.US) in enabledSetLower) {
                meta.dependencies.forEach { ref ->
                    val depName = parseDependencyRef(ref).first.lowercase(Locale.US)
                    dependentsMap.getOrPut(depName) { mutableListOf() }.add(meta.cleanTitle)
                }
            }
        }

        return parsedByFile.map { (file, result) ->
            val meta = result.getOrNull()
            val id = meta?.name ?: file.nameWithoutExtension
            val isEnabled = id.lowercase(Locale.US) in enabledSetLower

            val deps = if (meta != null) {
                buildDependencyList(meta, validByLower, enabledSetLower)
            } else {
                emptyList()
            }

            InstalledModItem(
                id = id,
                fileName = file.name,
                file = file,
                metadata = meta,
                parseError = result.exceptionOrNull()?.message,
                enabled = isEnabled,
                sizeBytes = file.length(),
                dependencies = deps,
                enabledDependents = dependentsMap[id.lowercase(Locale.US)].orEmpty().sorted(),
                workshopId = memory.recordForMod(id)?.workshopId,
                isPlugin = memory.isPlugin(id) || meta?.side == ModSide.SERVER || meta?.side == ModSide.NO_SYNC,
                startBlockingDeps = if (isEnabled && meta != null) report.forMod(meta.name) else emptyList(),
            )
        }.sortedWith(
            compareByDescending<InstalledModItem> { it.enabled }
                .thenBy { it.displayName.lowercase(Locale.US) },
        )
    }

    /**
     * Checks the enabled mods' required dependencies (modReferences) against the installed
     * `.tmod` files and enabled.json, the way tModLoader will when the server loads them.
     * Unreadable `.tmod` files are skipped.
     */
    fun dependencyReport(): DependencyReport {
        val files = modsDir.listFiles()
            ?.filter { it.isFile && it.extension.equals("tmod", ignoreCase = true) }
            .orEmpty()
        if (files.isEmpty()) return DependencyReport.EMPTY
        val enabledLower = readEnabledIds().map { it.lowercase(Locale.US) }.toSet()
        if (enabledLower.isEmpty()) return DependencyReport.EMPTY
        val infos = files.mapNotNull { file ->
            runCatching { TmodReader.read(file) }.getOrNull()?.let { meta ->
                meta.toDependencyInfo(meta.name.lowercase(Locale.US) in enabledLower)
            }
        }
        return ModDependencyResolver.check(infos)
    }

    /**
     * Ensures `enabled.json` exists inside this server's `Mods/` directory (writing `[]` if missing)
     * so tModLoader strictly loads ONLY the mods explicitly chosen for this server.
     */
    fun ensureEnabledFileExists() {
        if (!enabledFile.isFile) {
            writeEnabledIds(emptySet())
        }
    }

    fun readEnabledIds(): List<String> {
        if (!enabledFile.isFile) return emptyList()
        return runCatching {
            val arr = JSONArray(enabledFile.readText(Charsets.UTF_8))
            List(arr.length()) { idx -> arr.optString(idx) }.filter { it.isNotBlank() }
        }.getOrDefault(emptyList())
    }

    fun setModEnabled(modId: String, enable: Boolean): ModToggleOutcome {
        val items = listMods()
        val byLower = items.filter { it.metadata != null }.associateBy { it.id.lowercase(Locale.US) }
        val target = byLower[modId.lowercase(Locale.US)]
            ?: return ModToggleOutcome(false, errorMessage = "Mod '$modId' is not installed or is invalid.")

        val currentEnabled = readEnabledIds()
            .map { id -> byLower[id.lowercase(Locale.US)]?.id ?: id }
            .toMutableSet()
        val before = currentEnabled.toSet()

        if (enable) {
            val validated = mutableSetOf<String>()
            val missing = linkedMapOf<String, String>()

            fun enableRecursive(canonicalId: String, visiting: MutableSet<String>): Boolean {
                if (canonicalId in validated) return true
                if (!visiting.add(canonicalId)) return false
                val item = byLower[canonicalId.lowercase(Locale.US)] ?: return false
                val meta = item.metadata ?: return false

                for (ref in meta.dependencies) {
                    val (depName, minVer) = parseDependencyRef(ref)
                    val depItem = byLower[depName.lowercase(Locale.US)]
                    val depMeta = depItem?.metadata
                    if (depMeta == null || (minVer.isNotEmpty() && !versionAtLeast(depMeta.version, minVer))) {
                        val key = depMeta?.name ?: depName
                        val prev = missing[key]
                        if (prev == null || versionAtLeast(minVer, prev)) {
                            missing[key] = minVer
                        }
                        continue
                    }
                    enableRecursive(depMeta.name, visiting)
                }

                visiting.remove(canonicalId)
                currentEnabled.add(canonicalId)
                validated.add(canonicalId)
                return true
            }

            if (!enableRecursive(target.id, mutableSetOf())) {
                return ModToggleOutcome(false, errorMessage = "Circular dependency detected involving ${target.displayName}.")
            }

            if (missing.isNotEmpty()) {
                return ModToggleOutcome(
                    succeeded = false,
                    missingDependencies = missing,
                    errorMessage = "Missing required dependencies: " + missing.entries.joinToString { (k, v) ->
                        if (v.isNotEmpty()) "$k >= $v" else k
                    },
                )
            }

            writeEnabledIds(currentEnabled)
            val autoEnabled = (currentEnabled - before - target.id).sorted()
            return ModToggleOutcome(succeeded = true, autoChangedIds = autoEnabled)
        } else {
            currentEnabled.remove(target.id)
            var changed: Boolean
            do {
                changed = currentEnabled.removeAll { id ->
                    val meta = byLower[id.lowercase(Locale.US)]?.metadata ?: return@removeAll false
                    meta.dependencies.any { ref ->
                        val depName = parseDependencyRef(ref).first
                        val canonicalDep = byLower[depName.lowercase(Locale.US)]?.id ?: depName
                        canonicalDep !in currentEnabled
                    }
                }
            } while (changed)

            writeEnabledIds(currentEnabled)
            val autoDisabled = (before - currentEnabled - target.id).sorted()
            return ModToggleOutcome(succeeded = true, autoChangedIds = autoDisabled)
        }
    }

    fun enableAllServerSafe(): ModToggleOutcome {
        val items = listMods()
        val byLower = items.filter { it.metadata != null }.associateBy { it.id.lowercase(Locale.US) }
        val enabled = mutableSetOf<String>()
        val skipped = mutableListOf<String>()

        fun canEnableAllDeps(id: String, visiting: MutableSet<String>): Boolean {
            if (!visiting.add(id)) return false
            val meta = byLower[id.lowercase(Locale.US)]?.metadata ?: return false
            for (ref in meta.dependencies) {
                val (depName, minVer) = parseDependencyRef(ref)
                val depMeta = byLower[depName.lowercase(Locale.US)]?.metadata ?: return false
                if (minVer.isNotEmpty() && !versionAtLeast(depMeta.version, minVer)) return false
                if (!canEnableAllDeps(depMeta.name, visiting)) return false
            }
            visiting.remove(id)
            return true
        }

        items.forEach { item ->
            val meta = item.metadata ?: return@forEach
            if (!meta.side.isServerRelevant) return@forEach
            if (canEnableAllDeps(meta.name, mutableSetOf())) {
                enabled.add(meta.name)
            } else {
                skipped.add(meta.cleanTitle)
            }
        }

        writeEnabledIds(enabled)
        return ModToggleOutcome(
            succeeded = true,
            autoChangedIds = enabled.sorted(),
            errorMessage = if (skipped.isNotEmpty()) {
                "Skipped ${skipped.size} mod(s) with missing dependencies: ${skipped.take(3).joinToString()}"
            } else {
                null
            },
        )
    }

    fun disableClientOnlyMods(): Int {
        val items = listMods()
        val clientOnlyEnabled = items.filter { it.enabled && it.side == ModSide.CLIENT }
        if (clientOnlyEnabled.isEmpty()) return 0
        var count = 0
        clientOnlyEnabled.forEach { item ->
            if (setModEnabled(item.id, enable = false).succeeded) count++
        }
        return count
    }

    fun disableAll() {
        writeEnabledIds(emptySet())
    }

    fun importModStream(inputStream: InputStream, fallbackFileName: String): TmodMetadata {
        modsDir.mkdirs()
        val tempFile = File.createTempFile(".mod-import-", ".tmod", modsDir)
        try {
            FileOutputStream(tempFile).use { out ->
                inputStream.copyTo(out, bufferSize = 64 * 1024)
            }
            val metadata = TmodReader.read(tempFile, verifyHash = false)
            val targetFile = File(modsDir, "${metadata.name}.tmod")

            modsDir.listFiles()
                ?.filter { it.isFile && it != tempFile && it != targetFile && it.extension.equals("tmod", true) }
                ?.forEach { existing ->
                    val existingId = runCatching { TmodReader.read(existing).name }.getOrNull()
                    if (existingId.equals(metadata.name, ignoreCase = true)) {
                        existing.delete()
                    }
                }

            if (targetFile.exists()) targetFile.delete()
            if (!tempFile.renameTo(targetFile)) {
                tempFile.copyTo(targetFile, overwrite = true)
                tempFile.delete()
            }
            return metadata
        } catch (error: Exception) {
            tempFile.delete()
            throw if (error is IOException) error else IOException("Invalid .tmod file ($fallbackFileName): ${error.message}", error)
        }
    }

    fun deleteMod(mod: InstalledModItem): Boolean {
        if (mod.enabled) {
            setModEnabled(mod.id, enable = false)
        }
        memoryStore.removeModRecord(mod.id)
        return mod.file.delete()
    }

    fun restoreLastRunMods(): ModToggleOutcome {
        val mem = memoryStore.load()
        if (mem.lastRunModIds.isEmpty()) {
            disableAll()
            return ModToggleOutcome(succeeded = true, autoChangedIds = emptyList())
        }
        return applyModPack(ModPack("Last Run", mem.lastRunModIds, mem.lastRunAtMillis))
    }

    /**
     * Copies installed `.tmod` files and optional enabled selection from another server's
     * ModRepository into THIS server without sharing mutable state between the two servers.
     */
    fun copyModsFrom(sourceRepo: ModRepository, copyEnabledState: Boolean): Int {
        modsDir.mkdirs()
        val sourceMods = sourceRepo.listMods().filter { it.metadata != null }
        val sourceMemory = sourceRepo.memoryStore.load()
        var copied = 0
        for (mod in sourceMods) {
            val dest = File(modsDir, "${mod.id}.tmod")
            mod.file.copyTo(dest, overwrite = true)
            sourceMemory.recordForMod(mod.id)?.let { rec ->
                memoryStore.recordWorkshopModInstalled(
                    modId = rec.modId,
                    workshopId = rec.workshopId,
                    title = rec.title,
                    version = rec.version,
                    isPlugin = rec.isPlugin,
                )
            }
            copied++
        }
        if (copyEnabledState) {
            val sourceEnabled = sourceRepo.readEnabledIds()
            applyModPack(ModPack("Copied", sourceEnabled, System.currentTimeMillis()))
        }
        return copied
    }

    // -----------------------------------------------------------------
    // Mod Packs
    // -----------------------------------------------------------------
    fun listModPacks(): List<ModPack> {
        if (!packsFile.isFile) return emptyList()
        return runCatching {
            val arr = JSONArray(packsFile.readText(Charsets.UTF_8))
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val name = obj.optString("name").trim()
                    if (name.isEmpty()) continue
                    val idsArr = obj.optJSONArray("mods") ?: JSONArray()
                    val ids = List(idsArr.length()) { idx -> idsArr.optString(idx) }.filter { it.isNotBlank() }
                    add(ModPack(name = name, modIds = ids, savedAtMillis = obj.optLong("savedAt", 0L)))
                }
            }.sortedByDescending { it.savedAtMillis }
        }.getOrDefault(emptyList())
    }

    fun saveModPack(packName: String, modIds: List<String> = readEnabledIds()): ModPack {
        val cleanName = packName.trim().take(48)
        require(cleanName.isNotEmpty()) { "Mod pack name cannot be empty" }
        val existing = listModPacks().filterNot { it.name.equals(cleanName, ignoreCase = true) }
        val created = ModPack(
            name = cleanName,
            modIds = modIds.distinct().sorted(),
            savedAtMillis = System.currentTimeMillis(),
        )
        writeModPacks(listOf(created) + existing)
        return created
    }

    fun applyModPack(pack: ModPack): ModToggleOutcome {
        val items = listMods()
        val byLower = items.filter { it.metadata != null }.associateBy { it.id.lowercase(Locale.US) }
        val missingMods = mutableListOf<String>()
        val targetIds = mutableListOf<String>()

        pack.modIds.forEach { rawId ->
            val match = byLower[rawId.lowercase(Locale.US)]
            if (match == null) {
                missingMods.add(rawId)
            } else {
                targetIds.add(match.id)
            }
        }

        disableAll()
        val missingDeps = linkedMapOf<String, String>()
        targetIds.forEach { id ->
            val outcome = setModEnabled(id, enable = true)
            if (!outcome.succeeded) {
                missingDeps.putAll(outcome.missingDependencies)
            }
        }

        val warnings = buildList {
            if (missingMods.isNotEmpty()) add("Not installed: ${missingMods.joinToString()}")
            if (missingDeps.isNotEmpty()) add("Missing deps: ${missingDeps.keys.joinToString()}")
        }
        return ModToggleOutcome(
            succeeded = missingMods.isEmpty() && missingDeps.isEmpty(),
            autoChangedIds = readEnabledIds(),
            missingDependencies = missingDeps,
            errorMessage = warnings.joinToString(" · ").ifBlank { null },
        )
    }

    fun deleteModPack(packName: String) {
        val remaining = listModPacks().filterNot { it.name.equals(packName, ignoreCase = true) }
        writeModPacks(remaining)
    }

    private fun buildDependencyList(
        meta: TmodMetadata,
        installedByLower: Map<String, TmodMetadata>,
        enabledLower: Set<String>,
    ): List<ModDependencyInfo> {
        val out = mutableListOf<ModDependencyInfo>()
        fun append(refs: List<String>, optional: Boolean) {
            for (ref in refs) {
                val (depId, minVer) = parseDependencyRef(ref)
                if (depId.isEmpty()) continue
                val installed = installedByLower[depId.lowercase(Locale.US)]
                val state = when {
                    installed == null -> DependencyState.MISSING
                    minVer.isNotEmpty() && !versionAtLeast(installed.version, minVer) -> DependencyState.OUTDATED
                    installed.name.lowercase(Locale.US) in enabledLower -> DependencyState.ENABLED
                    else -> DependencyState.INSTALLED_DISABLED
                }
                out.add(
                    ModDependencyInfo(
                        modId = installed?.name ?: depId,
                        displayTitle = installed?.cleanTitle ?: depId,
                        requiredVersion = minVer,
                        installedVersion = installed?.version,
                        optional = optional,
                        state = state,
                    ),
                )
            }
        }
        append(meta.dependencies, optional = false)
        append(meta.optionalDependencies, optional = true)
        return out
    }

    private fun writeEnabledIds(ids: Set<String>) {
        modsDir.mkdirs()
        val json = JSONArray(ids.sorted()).toString(2)
        writeAtomic(enabledFile, json)
    }

    private fun writeModPacks(packs: List<ModPack>) {
        modsDir.mkdirs()
        val arr = JSONArray()
        packs.forEach { pack ->
            arr.put(
                JSONObject()
                    .put("name", pack.name)
                    .put("mods", JSONArray(pack.modIds))
                    .put("savedAt", pack.savedAtMillis),
            )
        }
        writeAtomic(packsFile, arr.toString(2))
    }

    private fun writeAtomic(target: File, text: String) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeText(text, Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
    }

    private fun TmodMetadata.toDependencyInfo(enabled: Boolean) = InstalledModInfo(
        name = name,
        version = version,
        enabled = enabled,
        displayName = cleanTitle,
        modReferences = dependencies,
        weakReferences = optionalDependencies,
    )

    companion object {
        fun parseDependencyRef(reference: String): Pair<String, String> =
            reference.substringBefore('@').trim() to reference.substringAfter('@', "").trim()

        fun versionAtLeast(actual: String, required: String): Boolean {
            if (required.isBlank()) return true
            val left = actual.split('.').map { it.toIntOrNull() ?: 0 }
            val right = required.split('.').map { it.toIntOrNull() ?: 0 }
            for (i in 0 until maxOf(left.size, right.size)) {
                val diff = left.getOrElse(i) { 0 }.compareTo(right.getOrElse(i) { 0 })
                if (diff != 0) return diff > 0
            }
            return true
        }
    }
}
