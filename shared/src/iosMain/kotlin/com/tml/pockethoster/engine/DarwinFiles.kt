@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package com.tml.pockethoster.engine

import com.tml.pockethoster.storage.ServerStorageLayout
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSBundle
import platform.Foundation.NSData
import platform.Foundation.NSDate
import platform.Foundation.NSFileCreationDate
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSize
import platform.Foundation.NSFileType
import platform.Foundation.NSFileTypeDirectory
import platform.Foundation.NSFileTypeSymbolicLink
import platform.Foundation.NSNumber
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.writeToFile
import platform.posix.memcpy

/**
 * Where the Darwin engine keeps things.
 *
 * - The runtime (Mono, base class library, bootstrap) is in the app bundle.
 * - Downloaded Terraria server files are in Application Support ([dataDir]), which the user never
 *   browses; server profiles are there too ([profilesRoot], as Android keeps them out of Files).
 * - Each server's own files are in `Documents/tML Pocket Hoster/servers/<uuid>/` ([serversRoot]), in
 *   the same layout as Android ([ServerStorageLayout]). With UIFileSharingEnabled the Files app
 *   shows it under On My iPhone > Pocket Hoster.
 */
class DarwinPaths(
    val bundleDir: String,
    val frameworksDir: String,
    val dataDir: String,
    /** The app's Documents folder; null keeps everything under [dataDir] (tests). */
    val documentsDir: String? = null,
) {
    /** System.Private.CoreLib.dll, the rest of the base class library and PocketHost.Bootstrap.dll. */
    val dotnetDir: String get() = "$bundleDir/dotnet"
    val bootstrapAssembly: String get() = "$dotnetDir/PocketHost.Bootstrap.dll"

    /**
     * System.Private.CoreLib compiled ahead of time for the interpreter (--aot=interp), which Mono
     * needs on Apple silicon: in Frameworks/ (where sideloading tools sign every dylib), or next to
     * CoreLib in builds made before it moved.
     */
    val coreLibAotImages: List<String>
        get() = listOf("$frameworksDir/System.Private.CoreLib.dll.dylib", "$dotnetDir/System.Private.CoreLib.dll.dylib")

    fun terrariaDir(version: String): String = "$dataDir/terraria/$version"

    /** `Documents/tML Pocket Hoster`: holds `servers/`, the only tree the user sees. */
    val serversRoot: String get() = "${documentsDir ?: dataDir}/${ServerStorageLayout.APP_DIR_NAME}"

    /** The user's tModLoader release (unpacked), visible in the Files app next to `servers/`. */
    val tmlDir: String get() = "$serversRoot/tModLoader"
    val tmlDll: String get() = "$tmlDir/tModLoader.dll"

    /** A tModLoader.zip the user dropped in (Files app); unpacked into [tmlDir] on install. */
    val tmlImportZip: String get() = "$serversRoot/tModLoader.zip"

    /** The JIT-less tModLoader copies the bootstrap writes (never shown to the user). */
    val cacheDir: String get() = "$dataDir/cache"

    /** Fatal-signal crash log, visible in the Files app next to `servers/`. */
    val crashLogFile: String get() = "$serversRoot/crash.log"

    /** Holds `profiles/<uuid>/server.properties`. */
    val profilesRoot: String get() = dataDir

    fun serversDir(): String = ServerStorageLayout.serversDir(serversRoot)
    fun serverDir(serverId: String): String = ServerStorageLayout.serverDir(serversRoot, serverId)

    /** Terraria's save folder (-savedirectory), like tModLoader's SaveData on Android. */
    fun saveDataDir(serverId: String): String = ServerStorageLayout.saveDataDir(serversRoot, serverId)
    fun worldsDir(serverId: String): String = ServerStorageLayout.worldsDir(serversRoot, serverId)
    fun logsDir(serverId: String): String = ServerStorageLayout.logsDir(serversRoot, serverId)
    fun latestLogFile(serverId: String): String = ServerStorageLayout.latestLogFile(serversRoot, serverId)
    fun configFile(serverId: String): String = ServerStorageLayout.serverConfigFile(serversRoot, serverId)

    fun profileFile(serverId: String): String = ServerStorageLayout.profileFile(profilesRoot, serverId)
    fun profilesDir(): String = ServerStorageLayout.profilesDir(profilesRoot)

    /** Folders earlier iOS builds used under Application Support; [DarwinServerStore] migrates them. */
    internal val legacyWorldsDir: String get() = "$dataDir/worlds"
    internal val legacyConfigDir: String get() = "$dataDir/config"
    internal val legacyTerrariaSaveDir: String get() = "$dataDir/terraria-save"

    /** Where migrated files that belong to no saved server go, so nothing is lost (visible in Files). */
    val recoveredDir: String get() = "$serversRoot/Recovered"

    companion object {
        fun default(): DarwinPaths {
            val bundle = NSBundle.mainBundle
            val support = NSSearchPathForDirectoriesInDomains(NSApplicationSupportDirectory, NSUserDomainMask, true)
                .firstOrNull() as String? ?: "${bundle.bundlePath}/../Library/Application Support"
            val documents = NSSearchPathForDirectoriesInDomains(NSDocumentDirectory, NSUserDomainMask, true)
                .firstOrNull() as String? ?: "$support/../../Documents"
            return DarwinPaths(
                bundleDir = bundle.bundlePath,
                frameworksDir = bundle.privateFrameworksPath ?: "${bundle.bundlePath}/Frameworks",
                dataDir = "$support/PocketHoster",
                documentsDir = documents,
            )
        }
    }
}

/** Small Foundation file helpers shared by the Darwin engine, the server store and the iOS app. */
object DarwinFs {
    private val fm: NSFileManager get() = NSFileManager.defaultManager

    fun exists(path: String): Boolean = fm.fileExistsAtPath(path)

    fun isDirectory(path: String): Boolean = fm.attributesOfItemAtPath(path, null)?.get(NSFileType) == NSFileTypeDirectory

    /** True for a symbolic link itself (attributesOfItemAtPath does not follow the last link). */
    fun isSymlink(path: String): Boolean = fm.attributesOfItemAtPath(path, null)?.get(NSFileType) == NSFileTypeSymbolicLink

    fun size(path: String): Long? = (fm.attributesOfItemAtPath(path, null)?.get(NSFileSize) as? NSNumber)?.longLongValue

    /** Names of [dir]'s direct children (hidden ones included), or empty when it is not readable. */
    fun list(dir: String): List<String> = fm.contentsOfDirectoryAtPath(dir, null)?.filterIsInstance<String>().orEmpty()

    fun read(path: String): ByteArray? = NSData.dataWithContentsOfFile(path)?.toByteArray()

    /** Moves [from] to [to]; fails (false) when [to] exists. */
    fun move(from: String, to: String): Boolean {
        mkdirs(to.substringBeforeLast('/'))
        return fm.moveItemAtPath(from, toPath = to, error = null)
    }

    /** When the file at [path] was created, or null. */
    fun creationDate(path: String): NSDate? = fm.attributesOfItemAtPath(path, null)?.get(NSFileCreationDate) as? NSDate

    fun copy(from: String, to: String): Boolean = fm.copyItemAtPath(from, toPath = to, error = null)

    /** Removes [path] and everything below it. True when nothing is left there. */
    fun remove(path: String): Boolean = !exists(path) || fm.removeItemAtPath(path, null) || !exists(path)

    /** [dir]/[name], or the first free "name (n).ext" in [dir]. */
    fun uniqueChild(dir: String, name: String): String {
        if (!exists("$dir/$name")) return "$dir/$name"
        val dot = name.lastIndexOf('.')
        val hasExt = dot > 0 && dot < name.length - 1
        val base = if (hasExt) name.substring(0, dot) else name
        val ext = if (hasExt) name.substring(dot) else ""
        var n = 1
        while (exists("$dir/$base ($n)$ext")) n++
        return "$dir/$base ($n)$ext"
    }

    fun mkdirs(path: String): Boolean =
        exists(path) || NSFileManager.defaultManager.createDirectoryAtPath(path, true, null, null)

    /** Writes [bytes] to [path] atomically (a temporary file renamed into place). */
    fun write(path: String, bytes: ByteArray): Boolean {
        mkdirs(path.substringBeforeLast('/'))
        val data = if (bytes.isEmpty()) {
            NSData()
        } else {
            bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.convert()) }
        }
        return data.writeToFile(path, atomically = true)
    }
}

@OptIn(ExperimentalForeignApi::class)
fun NSData.toByteArray(): ByteArray {
    val size = length.toInt()
    val out = ByteArray(size)
    if (size > 0) out.usePinned { memcpy(it.addressOf(0), bytes, length) }
    return out
}
