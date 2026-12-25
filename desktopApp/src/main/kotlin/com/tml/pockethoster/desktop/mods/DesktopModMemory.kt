package com.tml.pockethoster.desktop.mods

import java.io.File
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

data class WorkshopModRecord(
    val modId: String,
    val workshopId: String,
    val appId: Int,
    val title: String,
    val version: String,
    val isPlugin: Boolean,
    val installedAtMillis: Long,
)

data class ServerModMemoryState(
    val lastRunModIds: List<String> = emptyList(),
    val lastRunAtMillis: Long = 0L,
    val workshopRecords: Map<String, WorkshopModRecord> = emptyMap(),
    val pluginModIds: Set<String> = emptySet(),
    val installedWorkshopWorldIds: Set<String> = emptySet(),
    val installedWorkshopPackIds: Set<String> = emptySet(),
) {
    fun isWorkshopItemInstalled(appId: Int, workshopId: String): Boolean = when (appId) {
        1281930 -> workshopRecords.values.any { it.workshopId == workshopId }
        105600 -> workshopId in installedWorkshopWorldIds || workshopId in installedWorkshopPackIds
        else -> false
    }

    fun recordForMod(modId: String): WorkshopModRecord? =
        workshopRecords.entries.firstOrNull { it.key.equals(modId, ignoreCase = true) }?.value

    fun isPlugin(modId: String): Boolean =
        pluginModIds.any { it.equals(modId, ignoreCase = true) } ||
            recordForMod(modId)?.isPlugin == true
}

/**
 * Isolated per-server mod & plugin memory persisted at:
 * `<filesDir>/servers/<serverId>/SaveData/Mods/mod-memory.json`.
 *
 * Ensures every server remembers:
 * - The exact mods it used on its last run (`lastRunModIds`)
 * - Which Steam Workshop items were installed onto THIS specific server
 * - Which items are tagged as server plugins on THIS specific server
 */
class DesktopModMemoryStore(private val modsDir: File) {
    private val memoryFile: File get() = File(modsDir, "mod-memory.json")

    fun load(): ServerModMemoryState {
        if (!memoryFile.isFile) return ServerModMemoryState()
        return runCatching {
            val root = JSONObject(memoryFile.readText(Charsets.UTF_8))
            val lastRunArr = root.optJSONArray("lastRunModIds") ?: JSONArray()
            val lastRun = List(lastRunArr.length()) { idx -> lastRunArr.optString(idx) }
                .filter { it.isNotBlank() }

            val recordsObj = root.optJSONObject("workshopRecords") ?: JSONObject()
            val records = linkedMapOf<String, WorkshopModRecord>()
            val keys = recordsObj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val item = recordsObj.optJSONObject(key) ?: continue
                records[key] = WorkshopModRecord(
                    modId = item.optString("modId", key),
                    workshopId = item.optString("workshopId", ""),
                    appId = item.optInt("appId", 1281930),
                    title = item.optString("title", key),
                    version = item.optString("version", ""),
                    isPlugin = item.optBoolean("isPlugin", false),
                    installedAtMillis = item.optLong("installedAt", 0L),
                )
            }

            fun readStringSet(key: String): Set<String> {
                val arr = root.optJSONArray(key) ?: return emptySet()
                return buildSet {
                    for (i in 0 until arr.length()) {
                        arr.optString(i).takeIf { it.isNotBlank() }?.let(::add)
                    }
                }
            }

            ServerModMemoryState(
                lastRunModIds = lastRun,
                lastRunAtMillis = root.optLong("lastRunAt", 0L),
                workshopRecords = records,
                pluginModIds = readStringSet("pluginModIds"),
                installedWorkshopWorldIds = readStringSet("installedWorkshopWorldIds"),
                installedWorkshopPackIds = readStringSet("installedWorkshopPackIds"),
            )
        }.getOrDefault(ServerModMemoryState())
    }

    fun recordLastRun(enabledModIds: List<String>) {
        val current = load()
        save(
            current.copy(
                lastRunModIds = enabledModIds.distinct().sorted(),
                lastRunAtMillis = System.currentTimeMillis(),
            ),
        )
    }

    fun recordWorkshopModInstalled(
        modId: String,
        workshopId: String,
        title: String,
        version: String,
        isPlugin: Boolean,
    ) {
        val current = load()
        val updatedRecords = current.workshopRecords.toMutableMap()
        updatedRecords[modId] = WorkshopModRecord(
            modId = modId,
            workshopId = workshopId,
            appId = 1281930,
            title = title,
            version = version,
            isPlugin = isPlugin,
            installedAtMillis = System.currentTimeMillis(),
        )
        val updatedPlugins = current.pluginModIds.toMutableSet()
        if (isPlugin) updatedPlugins.add(modId)
        save(current.copy(workshopRecords = updatedRecords, pluginModIds = updatedPlugins))
    }

    fun recordWorkshopWorldInstalled(workshopId: String) {
        val current = load()
        save(current.copy(installedWorkshopWorldIds = current.installedWorkshopWorldIds + workshopId))
    }

    fun recordWorkshopPackInstalled(workshopId: String) {
        val current = load()
        save(current.copy(installedWorkshopPackIds = current.installedWorkshopPackIds + workshopId))
    }

    fun removeModRecord(modId: String) {
        val current = load()
        val updatedRecords = current.workshopRecords.filterKeys { !it.equals(modId, ignoreCase = true) }
        val updatedPlugins = current.pluginModIds.filterNot { it.equals(modId, ignoreCase = true) }.toSet()
        val updatedLastRun = current.lastRunModIds.filterNot { it.equals(modId, ignoreCase = true) }
        save(
            current.copy(
                lastRunModIds = updatedLastRun,
                workshopRecords = updatedRecords,
                pluginModIds = updatedPlugins,
            ),
        )
    }

    fun save(state: ServerModMemoryState) {
        modsDir.mkdirs()
        val recordsObj = JSONObject()
        state.workshopRecords.forEach { (key, rec) ->
            recordsObj.put(
                key,
                JSONObject()
                    .put("modId", rec.modId)
                    .put("workshopId", rec.workshopId)
                    .put("appId", rec.appId)
                    .put("title", rec.title)
                    .put("version", rec.version)
                    .put("isPlugin", rec.isPlugin)
                    .put("installedAt", rec.installedAtMillis),
            )
        }

        val root = JSONObject()
            .put("lastRunModIds", JSONArray(state.lastRunModIds))
            .put("lastRunAt", state.lastRunAtMillis)
            .put("workshopRecords", recordsObj)
            .put("pluginModIds", JSONArray(state.pluginModIds.sorted()))
            .put("installedWorkshopWorldIds", JSONArray(state.installedWorkshopWorldIds.sorted()))
            .put("installedWorkshopPackIds", JSONArray(state.installedWorkshopPackIds.sorted()))

        val tmp = File(modsDir, "${memoryFile.name}.tmp")
        tmp.writeText(root.toString(2), Charsets.UTF_8)
        if (!tmp.renameTo(memoryFile)) {
            tmp.copyTo(memoryFile, overwrite = true)
            tmp.delete()
        }
    }
}
