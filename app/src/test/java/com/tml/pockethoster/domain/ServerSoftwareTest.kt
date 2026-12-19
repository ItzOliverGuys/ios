package com.tml.pockethoster.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerSoftwareTest {

    @Test
    fun tModLoaderSupportsMods() {
        assertTrue(ServerSoftware.TMODLOADER.supportsMods)
    }

    @Test
    fun vanillaTerrariaDoesNotSupportMods() {
        assertFalse(ServerSoftware.TERRARIA.supportsMods)
    }

    @Test
    fun onlyTModLoaderSupportsMods() {
        assertEquals(
            listOf(ServerSoftware.TMODLOADER),
            ServerSoftware.entries.filter { it.supportsMods },
        )
    }
}
