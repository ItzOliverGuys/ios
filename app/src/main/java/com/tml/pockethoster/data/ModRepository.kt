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
import java.nio.file.Files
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
 * Manages `.tmod` files, per-server `enabled.json`, dependency resolution, and mod packs.
 *
 * When [libraryDir] is provided (the app-wide shared mod library `<filesDir>/mods-library/`):
 * - All servers share the same downloaded `.tmod` library (no re-downloading per server).
 * - Each server keeps its own independent `enabled.json`, `mod-memory.json`, and Mod Packs in [modsDir].
 * - Enabling/disabling mods (and launching the server) materializes ONLY this server's enabled
 *   `.tmod` files into [modsDir] (using hard links when supported, falling back to file copies).
 *
 * When [libraryDir] is null, operates purely inside [modsDir] (used by standalone unit tests).
 */
class ModRepository(
    private val modsDir: File,
    private val libraryDir: File? = null,
) {
    private val enabledFile: File get() = File(modsDir, "enabled.json")
    private val packsFile: File get() = File(modsDir, "pockethoster-modpacks.json")
    private val storageDir: File get() = libraryDir ?: modsDir
    private val isSharedMode: Boolean get() = libraryDir != null && libraryDir.absolutePath != modsDir.absolutePath

    val memoryStore: ServerModMemoryStore = ServerModMemoryStore(modsDir)
    val libraryMemoryStore: ServerModMemoryStore? = libraryDir?.let(::ServerModMemoryStore)

    private fun collectTmodFiles(): List<File> {
        val byKey = linkedMapOf<String, File>()

        if (libraryDir != null && libraryDir.isDirectory) {
            libraryDir.listFiles()
                ?.filter { it.isFile && it.extension.equals("tmod", ignoreCase = true) }
                ?.sortedBy { it.name.lowercase(Locale.US) }
                ?.forEach { file ->
                    byKey[file.name.lowercase(Locale.US)] = file
                }
        }

        if (modsDir.isDirectory && (!isSharedMode || modsDir != libraryDir)) {
            modsDir.listFiles()
                ?.filter { it.isFile && it.extension.equals("tmod", ignoreCase = true) }
                ?.sortedBy { it.name.lowercase(Locale.US) }
                ?.forEach { localFile ->
                    val key = localFile.name.lowercase(Locale.US)
                    if (isSharedMode && libraryDir != null) {
                        val libTarget = File(libraryDir, localFile.name)
                        if (!libTarget.isFile) {
                            libraryDir.mkdirs()
                            linkOrCopy(localFile, libTarget)
                        }
                        if (!byKey.containsKey(key)) {
                            byKey[key] = if (libTarget.isFile) libTarget else localFile
                        }
                    } else if (!byKey.containsKey(key)) {
                        byKey[key] = localFile
                    }
                }
        }

        return byKey.values.sortedBy { it.name.lowercase(Locale.US) }
    }

    fun listMods(): List<InstalledModItem> {
        val files = collectTmodFiles()

        val parsedByFile = files.map { file ->
            file to runCatching { TmodReader.readCached(file) }
        }

        val validByLower = linkedMapOf<String, TmodMetadata>()
        parsedByFile.forEach { (_, result) ->
            result.getOrNull()?.let { meta ->
                validByLower[meta.name.lowercase(Locale.US)] = meta
            }
        }

        val enabledSetLower = readEnabledIds().map { it.lowercase(Locale.US) }.toSet()
        val serverMem = memoryStore.load()
        val libMem = libraryMemoryStore?.load()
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

            val workshopId = serverMem.recordForMod(id)?.workshopId
                ?: libMem?.recordForMod(id)?.workshopId
            val isPlugin = serverMem.isPlugin(id) ||
                (libMem?.isPlugin(id) == true) ||
                meta?.side == ModSide.SERVER ||
                meta?.side == ModSide.NO_SYNC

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
                workshopId = workshopId,
                isPlugin = isPlugin,
                startBlockingDeps = if (isEnabled && meta != null) report.forMod(meta.name) else emptyList(),
            )
        }.sortedWith(
            compareByDescending<InstalledModItem> { it.enabled }
                .thenBy { it.displayName.lowercase(Locale.US) },
        )
    }

    fun dependencyReport(): DependencyReport {
        val files = collectTmodFiles()
        if (files.isEmpty()) return DependencyReport.EMPTY
        val enabledLower = readEnabledIds().map { it.lowercase(Locale.US) }.toSet()
        if (enabledLower.isEmpty()) return DependencyReport.EMPTY
        val infos = files.mapNotNull { file ->
            runCatching { TmodReader.readCached(file) }.getOrNull()?.let { meta ->
                meta.toDependencyInfo(meta.name.lowercase(Locale.US) in enabledLower)
            }
        }
        return ModDependencyResolver.check(infos)
    }

    fun ensureEnabledFileExists() {
        if (!enabledFile.isFile) {
            writeEnabledIds(emptySet())
        }
    }

    fun syncEnabledModsToServerDir(enabledIds: Collection<String> = readEnabledIds()) {
        if (!isSharedMode || libraryDir == null) return
        val enabledLower = enabledIds.map { it.lowercase(Locale.US) }.toSet()

        val libraryById = linkedMapOf<String, Pair<String, File>>()
        if (libraryDir.isDirectory) {
            libraryDir.listFiles()
                ?.filter { it.isFile && it.extension.equals("tmod", ignoreCase = true) }
                ?.forEach { file ->
                    val metaName = runCatching { TmodReader.readCached(file).name }.getOrNull()
                    val canonical = metaName ?: file.nameWithoutExtension
                    libraryById[canonical.lowercase(Locale.US)] = canonical to file
                    libraryById.putIfAbsent(file.nameWithoutExtension.lowercase(Locale.US), canonical to file)
                }
        }

        if (enabledLower.isNotEmpty()) {
            modsDir.mkdirs()
        }

        val activeFileNamesLower = mutableSetOf<String>()
        for (reqLower in enabledLower) {
            val pair = libraryById[reqLower] ?: continue
            val (canonicalName, srcFile) = pair
            val destFile = File(modsDir, "$canonicalName.tmod")
            activeFileNamesLower.add(destFile.name.lowercase(Locale.US))
            if (!destFile.isFile || destFile.length() != srcFile.length()) {
                linkOrCopy(srcFile, destFile)
            }
        }

        if (modsDir.isDirectory) {
            modsDir.listFiles()
                ?.filter { it.isFile && it.extension.equals("tmod", ignoreCase = true) }
                ?.forEach { localFile ->
                    if (localFile.name.lowercase(Locale.US) in activeFileNamesLower) return@forEach
                    val libCopy = File(libraryDir, localFile.name)
                    if (!libCopy.isFile) {
                        libraryDir.mkdirs()
                        linkOrCopy(localFile, libCopy)
                    }
                    if (libCopy.isFile && libCopy.length() == localFile.length()) {
                        localFile.delete()
                    }
                }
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
        storageDir.mkdirs()
        val tempFile = File.createTempFile(".mod-import-", ".tmod", storageDir)
        try {
            FileOutputStream(tempFile).use { out ->
                inputStream.copyTo(out, bufferSize = 64 * 1024)
            }
            val metadata = TmodReader.read(tempFile, verifyHash = true)
            val targetFile = File(storageDir, "${metadata.name}.tmod")

            storageDir.listFiles()
                ?.filter { it.isFile && it != tempFile && it != targetFile && it.extension.equals("tmod", true) }
                ?.forEach { existing ->
                    val existingId = runCatching { TmodReader.readCached(existing).name }.getOrNull()
                    if (existingId.equals(metadata.name, ignoreCase = true)) {
                        TmodReader.invalidateCache(existing)
                        existing.delete()
                    }
                }

            if (targetFile.exists()) {
                TmodReader.invalidateCache(targetFile)
                targetFile.delete()
            }
            if (!tempFile.renameTo(targetFile)) {
                tempFile.copyTo(targetFile, overwrite = true)
                tempFile.delete()
            }
            TmodReader.invalidateCache(targetFile)
            if (isSharedMode && readEnabledIds().any { it.equals(metadata.name, ignoreCase = true) }) {
                syncEnabledModsToServerDir()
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
        libraryMemoryStore?.removeModRecord(mod.id)
        TmodReader.invalidateCache(mod.file)
        var deleted = mod.file.delete()
        val localCopy = File(modsDir, mod.fileName)
        if (localCopy.isFile) {
            deleted = localCopy.delete() || deleted
        }
        if (libraryDir != null) {
            val libCopy = File(libraryDir, mod.fileName)
            if (libCopy.isFile) {
                deleted = libCopy.delete() || deleted
            }
        }
        return deleted
    }

    fun restoreLastRunMods(): ModToggleOutcome {
        val mem = memoryStore.load()
        if (mem.lastRunModIds.isEmpty()) {
            disableAll()
            return ModToggleOutcome(succeeded = true, autoChangedIds = emptyList())
        }
        return applyModPack(ModPack("Last Run", mem.lastRunModIds, mem.lastRunAtMillis))
    }

    fun copyModsFrom(sourceRepo: ModRepository, copyEnabledState: Boolean): Int {
        val sourceMods = sourceRepo.listMods().filter { it.metadata != null }
        val sourceMemory = sourceRepo.memoryStore.load()
        var copied = 0
        if (!isSharedMode) {
            modsDir.mkdirs()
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
        } else {
            copied = sourceMods.size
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

    fun replaceEnabledIds(ids: Collection<String>) {
        writeEnabledIds(ids.toSet())
    }

    private fun writeEnabledIds(ids: Set<String>) {
        modsDir.mkdirs()
        val json = JSONArray(ids.sorted()).toString(2)
        writeAtomic(enabledFile, json)
        syncEnabledModsToServerDir(ids)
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

    private fun linkOrCopy(src: File, dest: File) {
        dest.parentFile?.mkdirs()
        if (dest.exists()) dest.delete()
        runCatching {
            Files.createLink(dest.toPath(), src.toPath())
        }.onFailure {
            src.copyTo(dest, overwrite = true)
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
