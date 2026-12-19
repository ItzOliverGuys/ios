package com.tml.pockethoster.ui.model

import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.service.ServerRunState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerOverviewTest {
    @Test
    fun initialsUseWordInitialsOrAnAcronym() {
        assertEquals("CH", ServerInitials.of("Creative Hub"))
        assertEquals("SM", ServerInitials.of("SMP Server"))
        assertEquals("CA", ServerInitials.of("calamity"))
        assertEquals("MW", ServerInitials.of("  my   world  "))
        assertEquals("BR", ServerInitials.of("[Boss] Rush"))
        assertEquals("?", ServerInitials.of("  "))
        assertEquals("X", ServerInitials.of("x"))
    }

    @Test
    fun cardStatusLabels() {
        assertEquals(ServerCardStatus.OFFLINE, ServerCardStatus.of(ServerRunState.STOPPED))
        assertEquals(ServerCardStatus.OFFLINE, ServerCardStatus.of(ServerRunState.ERROR))
        assertEquals(ServerCardStatus.STARTING, ServerCardStatus.of(ServerRunState.STARTING))
        assertEquals(ServerCardStatus.ONLINE, ServerCardStatus.of(ServerRunState.RUNNING))
        assertEquals(ServerCardStatus.STOPPING, ServerCardStatus.of(ServerRunState.STOPPING))
    }

    @Test
    fun menuListsOnlyWorkingActionsAndBlocksDeleteWhileActive() {
        assertEquals(listOf(ServerMenuAction.DETAILS, ServerMenuAction.DELETE), ServerCardMenu.actions())
        assertTrue(ServerCardMenu.enabled(ServerMenuAction.DELETE, ServerRunState.STOPPED))
        assertTrue(ServerCardMenu.enabled(ServerMenuAction.DELETE, ServerRunState.ERROR))
        for (busy in listOf(ServerRunState.STARTING, ServerRunState.RUNNING, ServerRunState.STOPPING)) {
            assertFalse(ServerCardMenu.enabled(ServerMenuAction.DELETE, busy))
            assertTrue(ServerCardMenu.enabled(ServerMenuAction.DETAILS, busy))
        }
    }

    @Test
    fun settingsSectionsForTmodloader() {
        val sections = ServerSettingsLayout.sections(ServerSoftware.TMODLOADER)
        assertEquals(listOf(SettingsGroup.GAME, SettingsGroup.SERVER), sections.map { it.group })
        assertEquals(listOf(SettingsRow.GAMEPLAY, SettingsRow.WORLD, SettingsRow.MODS), sections[0].rows)
        assertEquals(listOf(SettingsRow.SOFTWARE, SettingsRow.PERFORMANCE, SettingsRow.NETWORK), sections[1].rows)
    }

    @Test
    fun terrariaHasNoModsRow() {
        val rows = ServerSettingsLayout.sections(ServerSoftware.TERRARIA).flatMap { it.rows }
        assertFalse(SettingsRow.MODS in rows)
        assertEquals(5, rows.size)
    }

    @Test
    fun dotnetMajorVersion() {
        assertEquals("8", ServerSettingsLayout.dotnetMajor("8.0.34"))
        assertEquals("10", ServerSettingsLayout.dotnetMajor("10.0.1"))
        assertEquals("8", ServerSettingsLayout.dotnetMajor(null))
        assertEquals("8", ServerSettingsLayout.dotnetMajor("weird"))
    }
}
