package com.tml.pockethoster.engine

import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.domain.WorldDifficulty
import com.tml.pockethoster.domain.WorldSettings
import com.tml.pockethoster.domain.WorldSize
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs

/** What the Darwin engine refuses, checked without starting the Mono runtime. */
class DarwinEngineRefusalTest {
    // A test executable has no app bundle with dotnet/, so the engine must say it can't run.
    private val engine = DarwinEngine(DarwinPaths(bundleDir = "/nonexistent", frameworksDir = "/nonexistent", dataDir = "/tmp/tph-test"))

    private fun server(software: ServerSoftware) = ServerConfig(
        id = "t1", name = "Test", software = software, version = "1.4.4.9",
        world = WorldSettings("W", WorldSize.SMALL, WorldDifficulty.NORMAL, "", 8, 7777), createdAt = 0,
    )

    @Test
    fun withoutTheRuntimeInTheBundleItIsUnavailable() {
        assertIs<EngineAvailability.Unavailable>(engine.availability())
        assertIs<EngineResult.NotAvailable>(engine.start(server(ServerSoftware.TERRARIA)))
        assertEquals(EngineRunState.STOPPED, engine.currentState.runState)
    }

    @Test
    fun tModLoaderNeedsTheRuntimeAndItsInstall() {
        // tModLoader runs JIT-less on iOS (TmlPatcher), but not without the runtime or before it is installed.
        assertIs<EngineResult.NotAvailable>(engine.start(server(ServerSoftware.TMODLOADER)))
        assertFalse(engine.isRuntimeInstalled(RuntimeInstallRequest(RuntimeComponents.TMODLOADER_SERVER, "latest")))
        assertFalse(engine.tModLoaderRanThisSession)
    }

    @Test
    fun unknownVersionsAndComponentsAreNotInstalled() {
        assertFalse(engine.isRuntimeInstalled(RuntimeInstallRequest("dotnet-runtime", "8.0.0")))
        var result: EngineResult? = null
        engine.installRuntime(RuntimeInstallRequest(RuntimeComponents.TERRARIA_SERVER, "9.9.9"), {}) { result = it }
        assertIs<EngineResult.Failed>(result)
        assertIs<EngineResult.Failed>(engine.stop())
        assertIs<EngineResult.Failed>(engine.sendCommand("help"))
    }
}
