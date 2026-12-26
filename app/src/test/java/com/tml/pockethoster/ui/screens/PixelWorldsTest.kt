package com.tml.pockethoster.ui.screens

import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.domain.WorldDifficulty
import com.tml.pockethoster.domain.WorldSettings
import com.tml.pockethoster.domain.WorldSize
import com.tml.pockethoster.ui.components.WorldCover
import com.tml.pockethoster.ui.theme.AppThemeStyle
import com.tml.pockethoster.ui.theme.GlassAccentPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PixelWorldsTest {
    private val first = ServerConfig(
        "one", "Zinc", ServerSoftware.TERRARIA, null,
        WorldSettings("World", WorldSize.SMALL, WorldDifficulty.NORMAL, "", 8, 7777), 10,
    )
    private val second = first.copy(id = "two", createdAt = 11, name = "Amber", software = ServerSoftware.TMODLOADER)
    private val third = first.copy(id = "three", createdAt = 12, name = "Fern")
    private val servers = listOf(first, third, second)

    @Test fun activeServerStaysFirstAcrossSortChanges() {
        assertEquals(listOf(first, second, third), orderedWorlds(servers, first.id, WorldSort.NAME))
        assertEquals(listOf(first, third, second), orderedWorlds(servers, first.id, WorldSort.TYPE))
        assertEquals(listOf(first, third, second), orderedWorlds(servers, first.id, WorldSort.RECENT))
    }

    @Test fun deletedPinOrEmptyListFallsBackSafely() {
        assertEquals(third, orderedWorlds(servers, "deleted", WorldSort.NAME).first())
        assertEquals(third, orderedWorlds(servers, null, WorldSort.TYPE).first())
        assertTrue(orderedWorlds(emptyList(), first.id, WorldSort.RECENT).isEmpty())
    }

    @Test fun eachCoverHasAStableUniqueKeyAndGif() {
        val all = WorldCover.entries
        assertEquals(12, all.size)
        assertEquals(all.size, all.distinctBy { it.gif }.size)
        all.forEach { assertEquals(it, WorldCover.fromKey(it.key)) }
        assertEquals(WorldCover.GROVE, WorldCover.fromKey(null))
        assertEquals(WorldCover.GROVE, WorldCover.fromKey("unknown"))
    }

    @Test fun previousAppearanceOptionsRemainSelectable() {
        AppThemeStyle.entries.forEach { assertEquals(it, AppThemeStyle.fromKey(it.storageKey)) }
        GlassAccentPreset.entries.forEach { assertEquals(it, GlassAccentPreset.fromKey(it.storageKey)) }
        assertEquals(AppThemeStyle.LIQUID_GLASS, AppThemeStyle.fromKey("liquid_glass"))
    }
}
