package com.tml.pockethoster.desktop.mods

import java.io.File
import java.nio.file.Files

data class ModConfigFile(
    val fileName: String,
    val displayName: String,
    val relativePath: List<String>,
    val sizeBytes: Long,
)

/**
 * Locates tModLoader JSON and HJSON configuration files inside `SaveData/ModConfigs`
 * for a specific mod or across an entire server so hosts can jump directly into the text editor.
 */
object ModConfigLocator {
    private val SUPPORTED_EXTENSIONS = setOf("json", "hjson")

    /**
     * Finds config files matching tModLoader's `<ModInternalName>_<ConfigName>.json` or
     * `<ModInternalName>.json` naming conventions inside [modConfigsDir].
     */
    fun findConfigsForMod(modConfigsDir: File, modId: String): List<ModConfigFile> {
        val cleanId = modId.trim()
        if (cleanId.isEmpty() || !modConfigsDir.isDirectory || Files.isSymbolicLink(modConfigsDir.toPath())) {
            return emptyList()
        }
        val prefix = "${cleanId}_"
        return listSupportedFiles(modConfigsDir)
            .filter { file ->
                val stem = file.nameWithoutExtension
                stem.equals(cleanId, ignoreCase = true) || stem.startsWith(prefix, ignoreCase = true)
            }
            .map { file -> toConfigFile(file, stripPrefix = prefix) }
            .sortedBy { it.displayName.lowercase() }
    }

    /** Lists every `.json` / `.hjson` config file in [modConfigsDir] for fallback browsing. */
    fun listAllConfigs(modConfigsDir: File): List<ModConfigFile> {
        if (!modConfigsDir.isDirectory || Files.isSymbolicLink(modConfigsDir.toPath())) {
            return emptyList()
        }
        return listSupportedFiles(modConfigsDir)
            .map { file -> toConfigFile(file, stripPrefix = null) }
            .sortedBy { it.fileName.lowercase() }
    }

    private fun listSupportedFiles(dir: File): List<File> =
        dir.listFiles()
            ?.filter { file ->
                file.isFile &&
                    !Files.isSymbolicLink(file.toPath()) &&
                    file.extension.lowercase() in SUPPORTED_EXTENSIONS
            }
            .orEmpty()

    private fun toConfigFile(file: File, stripPrefix: String?): ModConfigFile {
        val name = file.name
        val pretty = if (stripPrefix != null && name.startsWith(stripPrefix, ignoreCase = true)) {
            name.substring(stripPrefix.length).ifBlank { name }
        } else {
            name
        }
        return ModConfigFile(
            fileName = name,
            displayName = pretty,
            relativePath = listOf("SaveData", "ModConfigs", name),
            sizeBytes = file.length().coerceAtLeast(0L),
        )
    }
}
