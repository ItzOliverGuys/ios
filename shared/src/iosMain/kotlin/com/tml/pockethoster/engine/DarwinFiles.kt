@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package com.tml.pockethoster.engine

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSBundle
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.writeToFile
import platform.posix.memcpy

/**
 * Where the Darwin engine keeps things. The runtime (Mono, base class library, bootstrap) is in the
 * app bundle; everything downloaded or generated (Terraria's server files, worlds, configs) is in
 * Application Support, which the user never browses.
 */
class DarwinPaths(
    val bundleDir: String,
    val frameworksDir: String,
    val dataDir: String,
) {
    /** System.Private.CoreLib.dll, the rest of the base class library and PocketHost.Bootstrap.dll. */
    val dotnetDir: String get() = "$bundleDir/dotnet"
    val bootstrapAssembly: String get() = "$dotnetDir/PocketHost.Bootstrap.dll"

    fun terrariaDir(version: String): String = "$dataDir/terraria/$version"
    fun worldsDir(serverId: String): String = "$dataDir/worlds/$serverId"
    fun configFile(serverId: String): String = "$dataDir/config/$serverId.txt"

    /** Terraria's own save folder (-savedirectory): favorites.json and the like. */
    val terrariaSaveDir: String get() = "$dataDir/terraria-save"

    companion object {
        fun default(): DarwinPaths {
            val bundle = NSBundle.mainBundle
            val support = NSSearchPathForDirectoriesInDomains(NSApplicationSupportDirectory, NSUserDomainMask, true)
                .firstOrNull() as String? ?: "${bundle.bundlePath}/../Library/Application Support"
            return DarwinPaths(
                bundleDir = bundle.bundlePath,
                frameworksDir = bundle.privateFrameworksPath ?: "${bundle.bundlePath}/Frameworks",
                dataDir = "$support/PocketHoster",
            )
        }
    }
}

internal object DarwinFs {
    fun exists(path: String): Boolean = NSFileManager.defaultManager.fileExistsAtPath(path)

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
internal fun NSData.toByteArray(): ByteArray {
    val size = length.toInt()
    val out = ByteArray(size)
    if (size > 0) out.usePinned { memcpy(it.addressOf(0), bytes, length) }
    return out
}
