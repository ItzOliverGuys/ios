package com.tml.pockethoster.engine

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConsoleLogTest {
    @Test
    fun errorsAreRecognised() {
        assertTrue(ConsoleLog.isError("System.IO.FileNotFoundException: Could not load file or assembly 'X'"))
        assertTrue(ConsoleLog.isError("[bootstrap] The server stopped with System.Exception: boom"))
        assertTrue(ConsoleLog.isError("Server crash: 12/20/2026 23:06:39"))
        assertTrue(ConsoleLog.isError("[mono mono error] something broke"))
        assertTrue(ConsoleLog.isError("   at Terraria.Main.DedServ()", previousWasError = true))
        assertFalse(ConsoleLog.isError("   at Terraria.Main.DedServ()", previousWasError = false))
    }

    @Test
    fun normalServerOutputIsNotAnError() {
        assertFalse(ConsoleLog.isError("Error Logging Enabled."))
        assertFalse(ConsoleLog.isError("Listening on port 7777"))
        assertFalse(ConsoleLog.isError("<Server> hi"))
        assertFalse(ConsoleLog.isError("[tph-mono] execution mode: interpreter with AOT-compiled CoreLib (MONO_AOT_MODE_INTERP)"))
        assertFalse(ConsoleLog.isError("Settling liquids 29%"))
    }

    @Test
    fun progressLinesReplaceEachOther() {
        var lines = emptyList<EngineConsoleLine>()
        lines = ConsoleLog.append(lines, EngineConsoleLine("1", "Creating world - Seed: 1"), 10)
        lines = ConsoleLog.append(lines, EngineConsoleLine("2", "Settling liquids 29%"), 10)
        lines = ConsoleLog.append(lines, EngineConsoleLine("3", "Settling liquids 30%"), 10)
        lines = ConsoleLog.append(lines, EngineConsoleLine("4", "12.3% - Generating terrain - 40.0%"), 10)
        lines = ConsoleLog.append(lines, EngineConsoleLine("5", "12.4% - Generating terrain - 41.0%"), 10)
        assertEquals(listOf("Creating world - Seed: 1", "Settling liquids 30%", "12.4% - Generating terrain - 41.0%"), lines.map { it.text })
        assertNull(ConsoleLog.progressShape("Listening on port 7777"))
    }

    @Test
    fun keepsAtMostMaxLines() {
        var lines = emptyList<EngineConsoleLine>()
        for (i in 1..5) lines = ConsoleLog.append(lines, EngineConsoleLine("$i", "line $i"), 3)
        assertEquals(listOf("line 3", "line 4", "line 5"), lines.map { it.text })
    }

    @Test
    fun progressOfDifferentServersIsKept() {
        var lines = emptyList<EngineConsoleLine>()
        lines = ConsoleLog.append(lines, EngineConsoleLine("1", "Saving world data: 10%", scope = "a"), 10)
        lines = ConsoleLog.append(lines, EngineConsoleLine("2", "Saving world data: 20%", scope = "b"), 10)
        assertEquals(2, lines.size)
    }
}
