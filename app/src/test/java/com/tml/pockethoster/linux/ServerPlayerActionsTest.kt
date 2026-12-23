package com.tml.pockethoster.linux

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ServerPlayerActionsTest {
    @Test
    fun buildsSanitizedCommandsAndBlocksNewlineInjection() {
        assertEquals("kick Tiki", ServerPlayerActions.kickCommand("Tiki"))
        assertEquals("kick Tiki AFK too long", ServerPlayerActions.kickCommand("Tiki", "AFK too long"))
        assertEquals("kick Tikiexit", ServerPlayerActions.kickCommand("Tiki\nexit"))
        assertEquals("ban GriefBot", ServerPlayerActions.banCommand("GriefBot\r\n"))
        assertEquals("say Server restarting in 5m", ServerPlayerActions.sayCommand("Server restarting in 5m"))
        assertEquals("say @Shizu Check chest", ServerPlayerActions.mentionPlayerCommand("Shizu", "Check chest"))

        assertNull(ServerPlayerActions.kickCommand("   "))
        assertNull(ServerPlayerActions.banCommand("\n"))
        assertNull(ServerPlayerActions.sayCommand(""))
        assertNull(ServerPlayerActions.mentionPlayerCommand("Tiki", "   "))
    }
}
