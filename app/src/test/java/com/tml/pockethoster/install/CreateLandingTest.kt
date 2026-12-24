package com.tml.pockethoster.install

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class CreateLandingTest {
    @Test
    fun tModLoaderServerGetsItsOwnCopyButIsNotStarted() {
        assertEquals(AfterCreate.COPY_TMODLOADER, CreateLanding.decide(isTModLoaderServer = true, hasTModLoaderInstalled = true))
    }

    @Test
    fun missingTModLoaderShowsTheExistingMessage() {
        assertEquals(AfterCreate.TMODLOADER_MISSING, CreateLanding.decide(isTModLoaderServer = true, hasTModLoaderInstalled = false))
    }

    @Test
    fun nonTModLoaderServersGetNothing() {
        assertEquals(AfterCreate.NOTHING, CreateLanding.decide(isTModLoaderServer = false, hasTModLoaderInstalled = true))
        assertEquals(AfterCreate.NOTHING, CreateLanding.decide(isTModLoaderServer = false, hasTModLoaderInstalled = false))
    }

    @Test
    fun createNeverStartsAServer() {
        // The world is generated on the first Start, so the user can add mods before it exists.
        assertFalse(AfterCreate.entries.any { it.name.contains("START") })
    }

    @Test
    fun vanillaTerrariaGetsItsServerFilesCopiedWhenInstalled() {
        assertEquals(AfterCreate.COPY_TERRARIA, CreateLanding.decideFor(com.tml.pockethoster.domain.ServerSoftware.TERRARIA, false, hasTerrariaInstalled = true))
        assertEquals(AfterCreate.NOTHING, CreateLanding.decideFor(com.tml.pockethoster.domain.ServerSoftware.TERRARIA, true, hasTerrariaInstalled = false))
        assertEquals(AfterCreate.COPY_TMODLOADER, CreateLanding.decideFor(com.tml.pockethoster.domain.ServerSoftware.TMODLOADER, true, hasTerrariaInstalled = false))
    }

    @Test
    fun tModLoaderStillInstallingFromTheWizardShowsNoMissingMessage() {
        assertEquals(
            AfterCreate.NOTHING,
            CreateLanding.decideFor(com.tml.pockethoster.domain.ServerSoftware.TMODLOADER, false, hasTerrariaInstalled = false, softwareInstalling = true),
        )
        assertEquals(
            AfterCreate.TMODLOADER_MISSING,
            CreateLanding.decideFor(com.tml.pockethoster.domain.ServerSoftware.TMODLOADER, false, hasTerrariaInstalled = false, softwareInstalling = false),
        )
    }
}
