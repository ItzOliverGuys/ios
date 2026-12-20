package com.tml.pockethoster.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SharedDomainTest {
    private val server = ServerConfig(
        id = "s1", name = "Pocket", software = ServerSoftware.TERRARIA, version = "1.4.4.9",
        world = WorldSettings("My: World", WorldSize.MEDIUM, WorldDifficulty.EXPERT, "", 8, 7777),
        createdAt = 1L,
    )

    @Test
    fun configTextUsesGivenPathsAndNoModpathForVanilla() {
        val text = TerrariaServerConfigText.build(server, "/w/My_ World.wld", "/w", "/m")
        val lines = text.lines()
        assertEquals("My_ World", TerrariaServerConfigText.worldFileName(server))
        assertTrue("world=/w/My_ World.wld" in lines)
        assertTrue("worldpath=/w" in lines)
        assertTrue("autocreate=2" in lines)
        assertTrue("difficulty=1" in lines)
        assertFalse(lines.any { it.startsWith("modpath=") })
    }

    @Test
    fun readyLineAndDependencyCaseFolding() {
        assertTrue(TerrariaConsoleText.isReadyLine(": Listening on port 7777"))
        assertFalse(TerrariaConsoleText.isReadyLine("Loading world data"))
        val report = ModDependencyResolver.check(
            listOf(InstalledModInfo("A", "1.0", true, modReferences = listOf("b@2.0")), InstalledModInfo("B", "1.5", true)),
        )
        assertEquals(MissingReason.TOO_OLD, report.missing.single().reason)
    }
}
