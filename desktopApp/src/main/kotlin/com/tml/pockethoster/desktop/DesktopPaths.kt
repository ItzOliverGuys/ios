package com.tml.pockethoster.desktop

import com.tml.pockethoster.storage.ServerStorageLayout
import java.io.File
import java.util.Locale

enum class DesktopOs(val displayName: String) {
    WINDOWS("Windows"),
    LINUX("Linux"),
    MACOS("macOS");

    companion object {
        fun detect(osName: String = System.getProperty("os.name").orEmpty()): DesktopOs {
            val lower = osName.lowercase(Locale.ROOT)
            return when {
                "win" in lower -> WINDOWS
                "mac" in lower || "darwin" in lower -> MACOS
                else -> LINUX
            }
        }
    }
}

enum class DesktopArch(
    val dotnetRidSuffix: String,
    val frpArchSuffix: String,
) {
    X64("x64", "amd64"),
    ARM64("arm64", "arm64");

    companion object {
        fun detect(osArch: String = System.getProperty("os.arch").orEmpty()): DesktopArch {
            val lower = osArch.lowercase(Locale.ROOT)
            return if ("aarch64" in lower || "arm64" in lower) ARM64 else X64
        }
    }
}

/**
 * Resolves native OS data directories for servers, profiles, runtimes, snapshots, and frpc.
 *
 * Layout under [rootDir]:
 * - `servers/<uuid>/` — each server's own folder (`serverconfig.txt`, `SaveData/Worlds/`, `SaveData/Mods/`, `logs/`)
 * - `profiles/<uuid>/server.properties` — byte-compatible with Android and iOS
 * - `runtimes/terraria/<version>/` — official Terraria dedicated server files
 * - `runtimes/tmodloader/` — official tModLoader release files
 * - `runtimes/dotnet8/` — auto-installed Microsoft .NET 8 runtime (used when system `dotnet` 8 is absent)
 * - `runtimes/frpc/` — native `frpc` / `frpc.exe` binary
 * - `snapshots/<uuid>/` — rolling world backups (ZIP archives)
 * - `run/frp-<uuid>/` — temporary `frpc.toml` (deleted when the server stops)
 */
class DesktopPaths(
    val rootDir: File,
    val os: DesktopOs = DesktopOs.detect(),
    val arch: DesktopArch = DesktopArch.detect(),
) {
    val serversDir: File get() = File(rootDir, ServerStorageLayout.SERVERS_DIR_NAME)
    val profilesDir: File get() = File(rootDir, ServerStorageLayout.PROFILES_DIR_NAME)
    val runtimesDir: File get() = File(rootDir, "runtimes")
    val terrariaRuntimesDir: File get() = File(runtimesDir, "terraria")
    val tmlDir: File get() = File(runtimesDir, "tmodloader")
    val tmlDll: File get() = File(tmlDir, "tModLoader.dll")
    val tmlImportZip: File get() = File(rootDir, "tModLoader.zip")
    val dotnetDir: File get() = File(runtimesDir, "dotnet8")
    val dotnetBinary: File get() = File(dotnetDir, if (os == DesktopOs.WINDOWS) "dotnet.exe" else "dotnet")
    val frpDir: File get() = File(runtimesDir, "frpc")
    val frpBinary: File get() = File(frpDir, if (os == DesktopOs.WINDOWS) "frpc.exe" else "frpc")
    val snapshotsRootDir: File get() = File(rootDir, "snapshots")
    val runDir: File get() = File(rootDir, "run")
    val sharedModsLibraryDir: File get() = File(rootDir, "mods-library")
    val workshopBridgeDir: File get() = File(runtimesDir, "workshop-bridge")
    val workshopDownloadsDir: File get() = File(runDir, "workshop-downloads")
    val syncRootDir: File get() = rootDir
    val appearanceFile: File get() = File(rootDir, "appearance.properties")
    val worldCoversFile: File get() = File(rootDir, "world-covers.properties")
    val updatesDir: File get() = File(rootDir, "updates")

    fun serverDir(serverId: String): File = File(serversDir, serverId)
    fun saveDataDir(serverId: String): File = File(serverDir(serverId), ServerStorageLayout.SAVE_DATA_DIR_NAME)
    fun worldsDir(serverId: String): File = File(saveDataDir(serverId), ServerStorageLayout.WORLDS_DIR_NAME)
    fun modsDir(serverId: String): File = File(saveDataDir(serverId), ServerStorageLayout.MODS_DIR_NAME)
    fun modConfigsDir(serverId: String): File = File(saveDataDir(serverId), "ModConfigs")
    fun pluginsDir(serverId: String): File = File(saveDataDir(serverId), ServerStorageLayout.PLUGINS_DIR_NAME)
    fun resourcePacksDir(serverId: String): File = File(saveDataDir(serverId), ServerStorageLayout.RESOURCE_PACKS_DIR_NAME)
    fun logsDir(serverId: String): File = File(serverDir(serverId), ServerStorageLayout.LOGS_DIR_NAME)
    fun serverConfigFile(serverId: String): File = File(serverDir(serverId), ServerStorageLayout.SERVER_CONFIG_FILE_NAME)
    fun latestLogFile(serverId: String): File = File(logsDir(serverId), ServerStorageLayout.LATEST_LOG_FILE_NAME)
    fun profileDir(serverId: String): File = File(profilesDir, serverId)
    fun profileFile(serverId: String): File = File(profileDir(serverId), ServerStorageLayout.PROFILE_FILE_NAME)
    fun snapshotsDir(serverId: String): File = File(snapshotsRootDir, serverId)
    fun frpRunDir(serverId: String): File = File(runDir, "frp-$serverId")
    fun terrariaVersionDir(version: String): File = File(terrariaRuntimesDir, version)

    fun dotnetRid(): String = when (os) {
        DesktopOs.WINDOWS -> "win-${arch.dotnetRidSuffix}"
        DesktopOs.LINUX -> "linux-${arch.dotnetRidSuffix}"
        DesktopOs.MACOS -> "osx-${arch.dotnetRidSuffix}"
    }

    fun frpPlatformKey(): String = when (os) {
        DesktopOs.WINDOWS -> "windows_${arch.frpArchSuffix}"
        DesktopOs.LINUX -> "linux_${arch.frpArchSuffix}"
        DesktopOs.MACOS -> "darwin_${arch.frpArchSuffix}"
    }

    fun ensureBaseDirs() {
        rootDir.mkdirs()
        serversDir.mkdirs()
        profilesDir.mkdirs()
        runtimesDir.mkdirs()
    }

    companion object {
        fun default(
            os: DesktopOs = DesktopOs.detect(),
            arch: DesktopArch = DesktopArch.detect(),
            env: Map<String, String> = System.getenv(),
            userHome: String = System.getProperty("user.home").orEmpty(),
        ): DesktopPaths {
            val home = userHome.ifBlank { "." }
            val root = when (os) {
                DesktopOs.WINDOWS -> {
                    val appData = env["APPDATA"]?.takeIf { it.isNotBlank() }
                    if (appData != null) File(appData, ServerStorageLayout.APP_DIR_NAME)
                    else File(home, ServerStorageLayout.APP_DIR_NAME)
                }
                DesktopOs.MACOS -> File(home, "Library/Application Support/${ServerStorageLayout.APP_DIR_NAME}")
                DesktopOs.LINUX -> {
                    val xdg = env["XDG_DATA_HOME"]?.takeIf { it.isNotBlank() }
                    if (xdg != null) File(xdg, "tml-pocket-hoster")
                    else File(home, ".local/share/tml-pocket-hoster")
                }
            }
            return DesktopPaths(root, os, arch)
        }
    }
}
