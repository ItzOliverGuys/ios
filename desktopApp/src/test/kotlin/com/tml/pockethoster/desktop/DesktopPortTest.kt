package com.tml.pockethoster.desktop

import com.tml.pockethoster.desktop.mods.DesktopWorkshopBridge
import com.tml.pockethoster.desktop.mods.ModConfigLocator
import com.tml.pockethoster.domain.TerrariaTextCleaner
import com.tml.pockethoster.domain.PublicIpConfig
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.domain.ServerConfigValidator
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.domain.WorldDifficulty
import com.tml.pockethoster.domain.WorldSettings
import com.tml.pockethoster.domain.WorldSize
import com.tml.pockethoster.ui.app.TerrariaWorldNameGenerator
import com.tml.pockethoster.ui.app.AppUpdateCheckResult
import com.tml.pockethoster.ui.app.TextFileResult
import com.tml.pockethoster.desktop.sync.ServerSyncLink
import com.tml.pockethoster.desktop.sync.SyncStore
import com.tml.pockethoster.ui.app.SharedSyntaxHighlighter
import com.tml.pockethoster.ui.app.SharedTextEditHistory
import com.tml.pockethoster.ui.app.SyntaxLanguage
import com.tml.pockethoster.ui.app.WorldCoverId
import com.tml.pockethoster.ui.theme.AppAppearanceConfig
import com.tml.pockethoster.ui.theme.AppThemeMode
import com.tml.pockethoster.ui.theme.AppThemeStyle
import com.tml.pockethoster.ui.theme.GlassAccentPreset
import java.awt.Insets
import java.awt.Rectangle
import java.io.File
import java.util.UUID
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DesktopPortTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun detectsOsAndBuildsPlatformPaths() {
        assertEquals(DesktopOs.WINDOWS, DesktopOs.detect("Windows 11"))
        assertEquals(DesktopOs.LINUX, DesktopOs.detect("Linux"))
        assertEquals(DesktopOs.MACOS, DesktopOs.detect("Mac OS X"))

        val winPaths = DesktopPaths.default(
            os = DesktopOs.WINDOWS,
            arch = DesktopArch.X64,
            env = mapOf("APPDATA" to "/fake/AppData/Roaming"),
            userHome = "/fake/home",
        )
        assertEquals("win-x64", winPaths.dotnetRid())
        assertEquals("windows_amd64", winPaths.frpPlatformKey())
        assertEquals("frpc.exe", winPaths.frpBinary.name)
        assertEquals("dotnet.exe", winPaths.dotnetBinary.name)

        val linPaths = DesktopPaths.default(
            os = DesktopOs.LINUX,
            arch = DesktopArch.X64,
            env = mapOf("XDG_DATA_HOME" to "/fake/xdg"),
            userHome = "/fake/home",
        )
        assertEquals("linux-x64", linPaths.dotnetRid())
        assertEquals("linux_amd64", linPaths.frpPlatformKey())
        assertEquals("frpc", linPaths.frpBinary.name)
        assertEquals("dotnet", linPaths.dotnetBinary.name)
    }

    @Test
    fun launchBuilderAppliesAdaptiveDotnetGcTuningAndPhysicalRamCap() {
        val root = tempFolder.newFolder("launch")
        val gib = 1024L * 1024L * 1024L

        // 4 GB Windows laptop -> Workstation GC + ConserveMemory 9 + 65% (0x41) threshold
        val lowRamServer = sampleServer(memoryLimitMb = 1536)
        val lowSpec = DesktopLaunchBuilder.buildTmlLaunch(
            server = lowRamServer,
            dotnetBinary = File(root, "dotnet.exe"),
            tmlDir = File(root, "tml"),
            configFile = File(root, "serverconfig.txt"),
            os = DesktopOs.WINDOWS,
            totalSystemRamBytes = 4L * gib,
        )
        assertTrue(lowSpec.command.contains("-server"))
        assertTrue(lowSpec.command.contains("-nosteam"))
        assertEquals("0", lowSpec.envOverrides["DOTNET_gcServer"])
        assertNull(lowSpec.envOverrides["DOTNET_GCDynamicAdaptationMode"])
        assertEquals("9", lowSpec.envOverrides["DOTNET_GCConserveMemory"])
        assertEquals("41", lowSpec.envOverrides["DOTNET_GCHighMemPercent"])
        assertEquals("0", lowSpec.envOverrides["DOTNET_TieredPGO"])
        assertEquals("60000000", lowSpec.envOverrides["DOTNET_GCHeapHardLimit"])

        // 16 GB Linux PC -> Server GC + DATAS + ConserveMemory 7 + 75% (0x4B) threshold
        val highRamServer = sampleServer(memoryLimitMb = 4096)
        val highSpec = DesktopLaunchBuilder.buildTmlLaunch(
            server = highRamServer,
            dotnetBinary = File(root, "dotnet"),
            tmlDir = File(root, "tml"),
            configFile = File(root, "serverconfig.txt"),
            os = DesktopOs.LINUX,
            totalSystemRamBytes = 16L * gib,
        )
        assertEquals("1", highSpec.envOverrides["DOTNET_gcServer"])
        assertEquals("1", highSpec.envOverrides["DOTNET_GCDynamicAdaptationMode"])
        assertEquals("7", highSpec.envOverrides["DOTNET_GCConserveMemory"])
        assertEquals("4B", highSpec.envOverrides["DOTNET_GCHighMemPercent"])
        assertEquals("100000000", highSpec.envOverrides["DOTNET_GCHeapHardLimit"])
        assertEquals("2", highSpec.envOverrides["MALLOC_ARENA_MAX"])

        // Real physical RAM caps
        assertEquals(2560, DesktopLaunchBuilder.computeMaxServerMemoryMb(4L * gib, DesktopOs.WINDOWS))
        assertEquals(3072, DesktopLaunchBuilder.computeMaxServerMemoryMb(4L * gib, DesktopOs.LINUX))
        assertEquals(6144, DesktopLaunchBuilder.computeMaxServerMemoryMb(8L * gib, DesktopOs.WINDOWS))
        assertEquals(12288, DesktopLaunchBuilder.computeMaxServerMemoryMb(16L * gib, DesktopOs.WINDOWS))

        // OS-specific stdin encoding
        assertEquals(Charsets.UTF_16LE, DesktopLaunchBuilder.stdinCharset(DesktopOs.WINDOWS))
        assertEquals(Charsets.UTF_8, DesktopLaunchBuilder.stdinCharset(DesktopOs.LINUX))
        assertEquals(Charsets.UTF_8, DesktopLaunchBuilder.stdinCharset(DesktopOs.MACOS))
    }

    @Test
    fun telemetryTracksPlayersAndLowMemoryGuardHonorsCooldown() {
        val tracker = DesktopTelemetry.PlayerTracker()
        assertTrue(tracker.onLine("Tiki has joined."))
        assertTrue(tracker.onLine("Shizu has joined."))
        assertEquals(2 to listOf("Tiki", "Shizu"), tracker.snapshot())
        assertTrue(tracker.onLine("Tiki has left."))
        assertEquals(1 to listOf("Shizu"), tracker.snapshot())

        val guard = DesktopTelemetry.LowMemoryGuard(highRssRatio = 0.85, requiredConsecutive = 2, cooldownMs = 180_000L)
        val mib = 1024L * 1024L
        assertFalse(guard.evaluate(1800L * mib, 2048, 10_000L))
        assertTrue(guard.evaluate(1850L * mib, 2048, 14_000L))
        assertFalse(guard.evaluate(1900L * mib, 2048, 50_000L))
        assertFalse(guard.evaluate(1900L * mib, 2048, 54_000L))
        assertTrue(guard.evaluate(1900L * mib, 2048, 200_000L))
    }

    @Test
    fun appearanceDefaultsToPixelWorldsMintAndPersistsWorldCovers() {
        val prefsDir = tempFolder.newFolder("prefs")
        val store = DesktopAppearanceStore(File(prefsDir, "appearance.properties"))
        val initial = store.load()
        assertEquals(AppThemeStyle.PIXEL, initial.style)
        assertEquals(AppThemeMode.DARK, initial.mode)
        assertEquals(GlassAccentPreset.MINT, initial.accent)
        assertTrue(initial.animatedWorlds)

        val updated = initial.copy(
            style = AppThemeStyle.TML_CLASSIC,
            mode = AppThemeMode.LIGHT,
            accent = GlassAccentPreset.CYAN,
            animatedWorlds = false,
        )
        store.save(updated)
        val reloaded = store.load()
        assertEquals(AppThemeStyle.TML_CLASSIC, reloaded.style)
        assertEquals(AppThemeMode.LIGHT, reloaded.mode)
        assertEquals(GlassAccentPreset.CYAN, reloaded.accent)
        assertFalse(reloaded.animatedWorlds)

        // Per-server world cover persistence + bundled GIF verification
        val coverFile = File(prefsDir, "world-covers.properties")
        val covers = DesktopWorldCoverStore(coverFile)
        assertEquals(WorldCoverId.GROVE.key, covers.getCoverKey("srv-1"))
        covers.setCoverKey("srv-1", WorldCoverId.ECLIPSE.key)
        assertEquals(WorldCoverId.ECLIPSE.key, DesktopWorldCoverStore(coverFile).getCoverKey("srv-1"))
        covers.setCoverKey("srv-1", null)
        assertEquals(WorldCoverId.GROVE.key, DesktopWorldCoverStore(coverFile).getCoverKey("srv-1"))

        WorldCoverId.entries.forEach { cover ->
            val bytes = DesktopGifCache.loadGifBytes(cover.key)
            assertNotNull("Missing bundled GIF for ${cover.key}", bytes)
            assertTrue("Empty GIF for ${cover.key}", bytes!!.size > 1000)
        }
    }

    @Test
    fun workshopCollectionParsingModConfigLocatorAndNameGeneratorWork() {
        assertEquals(
            "3423915382",
            DesktopWorkshopBridge.extractCollectionId("https://steamcommunity.com/sharedfiles/filedetails/?id=3423915382"),
        )
        assertEquals("2824688072", DesktopWorkshopBridge.extractCollectionId("2824688072"))

        val cfgDir = tempFolder.newFolder("ModConfigs")
        File(cfgDir, "CalamityMod_CalamityConfig.json").writeText("{}")
        File(cfgDir, "MagicStorage_Config.json").writeText("{}")
        val found = ModConfigLocator.findConfigsForMod(cfgDir, "CalamityMod")
        assertEquals(listOf("CalamityConfig.json"), found.map { it.displayName })

        val rng = Random(42)
        repeat(50) {
            val generated = TerrariaWorldNameGenerator.generate(random = rng)
            assertNull(ServerConfigValidator.validateName(generated.serverName))
            assertNull(ServerConfigValidator.validateWorldName(generated.worldName))
        }

        val cleaned = TerrariaTextCleaner.stripTags("[url=https://x]Link[/url] [img]https://a/b.png[/img] [*] Item")
        assertFalse(cleaned.contains("[/url]"))
        assertFalse(cleaned.contains("b.png"))
        assertTrue(cleaned.contains("• Item"))
    }

    @Test
    fun platformPersistsProfilesConfinesFilesAndManagesSnapshots() {
        val root = tempFolder.newFolder("desktop-root")
        val paths = DesktopPaths(root, DesktopOs.LINUX, DesktopArch.X64)
        val platform = DesktopAppPlatform(paths)

        val server = sampleServer(memoryLimitMb = 4096)
        assertNull(platform.saveServer(server))

        val loaded = platform.loadServers()
        assertEquals(1, loaded.size)
        assertEquals(server.name, loaded.first().name)
        assertEquals(4096, loaded.first().memoryLimitMb)

        assertNull(platform.createFolder(server.id, emptyList(), "SaveData"))
        assertNull(platform.writeTextFile(server.id, listOf("SaveData", "note.txt"), "hello pc"))
        val read = platform.readTextFile(server.id, listOf("SaveData", "note.txt"))
        assertTrue(read is TextFileResult.Text && read.text == "hello pc")
        assertNull(platform.resolveConfined(server.id, listOf("..", "profiles")))

        val worldsDir = paths.worldsDir(server.id).apply { mkdirs() }
        val wld = File(worldsDir, "TestWorld.wld")
        wld.writeText("original-world-bytes")
        assertTrue(platform.worldFileExists(server))
        assertNull(platform.createWorldSnapshot(server, automatic = false))

        val snaps = platform.listWorldSnapshots(server)
        assertEquals(1, snaps.size)
        assertFalse(snaps.first().automatic)

        wld.writeText("corrupted-world-bytes")
        assertNull(platform.restoreWorldSnapshot(server, snaps.first().id))
        assertEquals("original-world-bytes", wld.readText())

        assertNull(platform.deleteWorldSnapshot(server, snaps.first().id))
        assertTrue(platform.listWorldSnapshots(server).isEmpty())

        assertNull(platform.deleteServer(server.id))
        assertTrue(platform.loadServers().isEmpty())
        assertNotNull(platform.lanEndpoint(7777))
    }

    @Test
    fun zipCreateExtractSyntaxHighlightUndoRedoAndSyncIntervalsWork() {
        val root = tempFolder.newFolder("parity")
        val paths = DesktopPaths(root, DesktopOs.LINUX, DesktopArch.X64).apply { ensureBaseDirs() }
        val platform = DesktopAppPlatform(paths)
        val server = sampleServer(memoryLimitMb = 1536)
        assertNull(platform.saveServer(server))

        // ZIP creation & extraction inside confined server directory
        assertNull(platform.createTextFile(server.id, emptyList(), "a.txt"))
        assertNull(platform.writeTextFile(server.id, listOf("a.txt"), "hello-zip"))
        assertNull(platform.createZipArchive(server.id, emptyList(), listOf("a.txt"), "bundle.zip"))
        assertNull(platform.deleteItem(server.id, listOf("a.txt")))
        assertNull(platform.extractZipArchive(server.id, listOf("bundle.zip")))
        val extracted = platform.readTextFile(server.id, listOf("a.txt"))
        assertTrue(extracted is TextFileResult.Text && extracted.text == "hello-zip")

        // Syntax highlighting & Undo/Redo history
        assertEquals(SyntaxLanguage.KeyValue, SharedSyntaxHighlighter.languageFor("serverconfig.txt"))
        assertEquals(SyntaxLanguage.Json, SharedSyntaxHighlighter.languageFor("CalamityMod_Config.json"))
        assertTrue(SharedSyntaxHighlighter.tokenize("port=7777\n# comment", SyntaxLanguage.KeyValue).isNotEmpty())
        assertTrue(SharedSyntaxHighlighter.tokenize("{\"enabled\": true}", SyntaxLanguage.Json).isNotEmpty())

        val hist = SharedTextEditHistory("v1")
        hist.record("v2", 2_000L)
        hist.record("v3", 4_000L)
        assertEquals("v2", hist.undo())
        assertEquals("v1", hist.undo())
        assertEquals("v2", hist.redo())

        // SyncStore interval persistence
        val syncStore = SyncStore(paths.syncRootDir)
        syncStore.saveLink(ServerSyncLink(serverId = server.id, groupId = "g1", groupName = "Friends", syncIntervalMinutes = 15))
        assertEquals(15, syncStore.getLinkForServer(server.id)?.syncIntervalMinutes)
        assertEquals("Friends", platform.loadHomeSyncBadges()[server.id]?.groupName)
    }

    @Test
    fun customWindowChromeComputesTaskbarSafeBoundsResizeAndBackdrop() {
        // Taskbar-safe work area (1920x1080 with 40px bottom Windows taskbar)
        val work = DesktopWindowChrome.computeWorkAreaBounds(
            screenBounds = Rectangle(0, 0, 1920, 1080),
            insets = Insets(0, 0, 40, 0),
        )
        assertEquals(Rectangle(0, 0, 1920, 1040), work)

        // Bottom-right resize + minimum size clamping
        val start = Rectangle(100, 100, 900, 600)
        val grown = DesktopWindowChrome.computeResizedBounds(start, WindowResizeEdge.BOTTOM_RIGHT, dx = 120, dy = 80)
        assertEquals(Rectangle(100, 100, 1020, 680), grown)

        val clamped = DesktopWindowChrome.computeResizedBounds(start, WindowResizeEdge.TOP_LEFT, dx = 500, dy = 400)
        assertEquals(DesktopWindowChrome.MIN_WINDOW_WIDTH, clamped.width)
        assertEquals(DesktopWindowChrome.MIN_WINDOW_HEIGHT, clamped.height)
        assertEquals(100 + (900 - DesktopWindowChrome.MIN_WINDOW_WIDTH), clamped.x)
        assertEquals(100 + (600 - DesktopWindowChrome.MIN_WINDOW_HEIGHT), clamped.y)

        // Laptop-safe initial window size (1366x768 with 40px taskbar -> fits cleanly above taskbar)
        val laptopDim = DesktopWindowChrome.computeInitialWindowSize(workAreaWidth = 1366, workAreaHeight = 728)
        assertTrue(laptopDim.width <= 1220)
        assertTrue(laptopDim.height < 728)

        // Large 1080p monitor keeps preferred 1220x800
        val desktopDim = DesktopWindowChrome.computeInitialWindowSize(workAreaWidth = 1920, workAreaHeight = 1040)
        assertEquals(1220, desktopDim.width)
        assertEquals(800, desktopDim.height)

        // Drag-to-restore keeps cursor anchored on the title bar without going above monitor top
        val restoredPos = DesktopWindowChrome.computeDragRestoreLocation(
            mouseX = 960,
            mouseY = 12,
            anchorRatioX = 0.5f,
            restoredWidth = 1000,
            minY = 0,
        )
        assertEquals(460, restoredPos.x)
        assertEquals(0, restoredPos.y)

        // Theme backdrops
        assertEquals(0x0E1222, DesktopWindowChrome.backdropRgb(AppAppearanceConfig(style = AppThemeStyle.PIXEL), dark = true))
        assertEquals(0xF1F4FF, DesktopWindowChrome.backdropRgb(AppAppearanceConfig(style = AppThemeStyle.PIXEL), dark = false))
        assertEquals(0x131B37, DesktopWindowChrome.backdropRgb(AppAppearanceConfig(style = AppThemeStyle.TML_CLASSIC), dark = true))
    }

    @Test
    fun appUpdaterComparesVersionsAndParsesGitHubReleasesForWindowsAndLinux() {
        assertTrue(DesktopAppUpdater.isNewerVersion("1.14.42", "1.14.5"))
        assertTrue(DesktopAppUpdater.isNewerVersion("pc-v1.15.0", "1.14.99"))
        assertFalse(DesktopAppUpdater.isNewerVersion("1.14.5", "1.14.5"))
        assertFalse(DesktopAppUpdater.isNewerVersion("1.14.4", "1.14.5"))

        val sampleJson = """
            [
              {
                "tag_name": "pc-v1.14.42",
                "name": "tML Pocket Hoster PC v0.14.5-b42",
                "draft": false,
                "prerelease": true,
                "html_url": "https://github.com/KinglessCrown/tML-Pocket-Hoster/releases/tag/pc-v1.14.42",
                "body": "In-place updater and window fixes",
                "assets": [
                  {
                    "name": "tML-Pocket-Hoster-1.14.42-windows-x64.exe",
                    "browser_download_url": "https://example.invalid/win.exe",
                    "size": 12345678
                  },
                  {
                    "name": "tML-Pocket-Hoster-1.14.42-linux-amd64.deb",
                    "browser_download_url": "https://example.invalid/linux.deb",
                    "size": 11223344
                  }
                ]
              }
            ]
        """.trimIndent()

        val winRes = DesktopAppUpdater.parseReleasesResponse(sampleJson, "1.14.5", DesktopOs.WINDOWS)
        assertTrue(winRes is AppUpdateCheckResult.UpdateAvailable)
        val winUpdate = (winRes as AppUpdateCheckResult.UpdateAvailable).update
        assertEquals("tML-Pocket-Hoster-1.14.42-windows-x64.exe", winUpdate.assetName)
        assertEquals("1.14.42", winUpdate.packageVersion)

        val linuxRes = DesktopAppUpdater.parseReleasesResponse(sampleJson, "1.14.5", DesktopOs.LINUX)
        assertTrue(linuxRes is AppUpdateCheckResult.UpdateAvailable)
        assertEquals("tML-Pocket-Hoster-1.14.42-linux-amd64.deb", (linuxRes as AppUpdateCheckResult.UpdateAvailable).update.assetName)

        val sameRes = DesktopAppUpdater.parseReleasesResponse(sampleJson, "1.14.42", DesktopOs.WINDOWS)
        assertTrue(sameRes is AppUpdateCheckResult.UpToDate)
    }

    private fun sampleServer(memoryLimitMb: Int?): ServerConfig = ServerConfig(
        id = UUID.randomUUID().toString(),
        name = "Calamity PC",
        software = ServerSoftware.TMODLOADER,
        version = "tModLoader",
        world = WorldSettings(
            worldName = "TestWorld",
            worldSize = WorldSize.LARGE,
            difficulty = WorldDifficulty.EXPERT,
            seed = "",
            maxPlayers = 8,
            port = 27777,
        ),
        createdAt = System.currentTimeMillis(),
        memoryLimitMb = memoryLimitMb,
        publicIp = PublicIpConfig(enabled = true, remotePort = 27777),
    )
}
