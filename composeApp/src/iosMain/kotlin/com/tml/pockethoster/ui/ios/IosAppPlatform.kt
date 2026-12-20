@file:OptIn(ExperimentalForeignApi::class)

package com.tml.pockethoster.ui.ios

import com.tml.pockethoster.engine.DarwinPaths
import com.tml.pockethoster.ui.app.AppPlatform
import com.tml.pockethoster.ui.app.ServerFileEntry
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSize
import platform.Foundation.NSFileType
import platform.Foundation.NSFileTypeDirectory
import platform.Foundation.NSNumber

/**
 * What iOS offers the shared UI. The Darwin engine runs vanilla Terraria inside the app, so there
 * is no tModLoader (no JIT), no force stop (no separate process), no RAM allocation, no file
 * operations yet, and profiles are kept in memory only.
 */
class IosAppPlatform(private val paths: DarwinPaths) : AppPlatform {
    override val displayName: String = "iOS"
    override val tModLoaderSupported: Boolean = false
    override val forceStopSupported: Boolean = false
    override val memoryAllocationSupported: Boolean = false
    override val fileOperationsSupported: Boolean = false
    override val profilesPersisted: Boolean = false

    /** The server's worlds folder and its server config, by name only (never the app's data path). */
    override fun serverFolderEntries(serverId: String): List<ServerFileEntry> {
        val entries = ArrayList<ServerFileEntry>()
        val worlds = paths.worldsDir(serverId)
        if (exists(worlds)) {
            entries += ServerFileEntry(name = "Worlds", isDirectory = true, sizeBytes = null, children = list(worlds))
        }
        val config = paths.configFile(serverId)
        if (exists(config)) {
            entries += ServerFileEntry(name = "serverconfig.txt", isDirectory = false, sizeBytes = size(config))
        }
        return entries
    }

    /** Not known yet: reading the Wi-Fi address needs network APIs this build does not use. */
    override fun lanEndpoint(port: Int): String? = null

    private fun exists(path: String): Boolean = NSFileManager.defaultManager.fileExistsAtPath(path)

    private fun list(dir: String): List<ServerFileEntry> {
        val names = NSFileManager.defaultManager.contentsOfDirectoryAtPath(dir, null)?.filterIsInstance<String>().orEmpty()
        return names.sorted().map { name ->
            val path = "$dir/$name"
            ServerFileEntry(name = name, isDirectory = isDirectory(path), sizeBytes = size(path))
        }
    }

    private fun attributes(path: String): Map<Any?, *>? = NSFileManager.defaultManager.attributesOfItemAtPath(path, null)

    private fun isDirectory(path: String): Boolean = attributes(path)?.get(NSFileType) == NSFileTypeDirectory

    private fun size(path: String): Long? = (attributes(path)?.get(NSFileSize) as? NSNumber)?.longLongValue
}
