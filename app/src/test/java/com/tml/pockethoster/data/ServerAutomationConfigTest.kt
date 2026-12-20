package com.tml.pockethoster.data

import com.tml.pockethoster.domain.ServerAutomationConfig
import com.tml.pockethoster.domain.ServerDraft
import com.tml.pockethoster.domain.ServerSoftware
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ServerAutomationConfigTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun automationSettingsPersistAcrossReloadsAndNormalizeIntervals() {
        val filesDir = tempFolder.newFolder("auto-files")
        val repo = ServerRepository(filesDir)
        val created = repo.createServer(
            ServerDraft(name = "AutoSrv", software = ServerSoftware.TMODLOADER, worldName = "AutoWorld"),
        )
        assertEquals(ServerAutomationConfig(), created.automation)

        val updated = repo.setAutomation(
            created.id,
            ServerAutomationConfig(
                autoRestartOnCrash = true,
                autoSaveIntervalMinutes = 30,
                autoSnapshotOnStart = false,
                restartAfterFirstWorldGen = true,
            ),
        )
        assertTrue(updated.automation.autoRestartOnCrash)
        assertEquals(30, updated.automation.autoSaveIntervalMinutes)
        assertFalse(updated.automation.autoSnapshotOnStart)
        assertTrue(updated.automation.restartAfterFirstWorldGen)

        val reloaded = ServerRepository(filesDir).loadServer(created.id)!!
        assertEquals(updated.automation, reloaded.automation)

        // Unsupported interval falls back to 0 (Off)
        val normalized = repo.setAutomation(created.id, ServerAutomationConfig(autoSaveIntervalMinutes = 999))
        assertEquals(0, normalized.automation.autoSaveIntervalMinutes)
    }
}
