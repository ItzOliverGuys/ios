package com.tml.pockethoster.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerConfigValidatorTest {
    private fun validDraft(
        software: ServerSoftware = ServerSoftware.TERRARIA,
    ) = ServerDraft(
        name = "Weekend World",
        software = software,
        worldName = "Main World",
        worldSize = WorldSize.MEDIUM,
        difficulty = WorldDifficulty.EXPERT,
        seed = "lime",
        maxPlayers = 8,
        port = 7777,
    )

    @Test
    fun validDraftsForBothSoftwareHaveNoIssues() {
        assertTrue(ServerConfigValidator.validate(validDraft(ServerSoftware.TERRARIA)).isEmpty())
        assertTrue(ServerConfigValidator.validate(validDraft(ServerSoftware.TMODLOADER)).isEmpty())
    }

    @Test
    fun nameIsRequiredAndBounded() {
        assertEquals(
            ValidationIssue.NAME_REQUIRED,
            ServerConfigValidator.validateName("   "),
        )
        assertEquals(
            ValidationIssue.NAME_TOO_LONG,
            ServerConfigValidator.validateName("a".repeat(ServerConfigValidator.MAX_NAME_LENGTH + 1)),
        )
        assertEquals(
            ValidationIssue.NAME_INVALID,
            ServerConfigValidator.validateName("Bad\nName"),
        )
        assertNull(ServerConfigValidator.validateName("Valid Name"))
    }

    @Test
    fun worldNameIsRequiredAndRejectsPathCharacters() {
        assertEquals(
            ValidationIssue.WORLD_NAME_REQUIRED,
            ServerConfigValidator.validateWorldName(""),
        )
        assertEquals(
            ValidationIssue.WORLD_NAME_INVALID,
            ServerConfigValidator.validateWorldName("path/world"),
        )
        assertEquals(
            ValidationIssue.WORLD_NAME_INVALID,
            ServerConfigValidator.validateWorldName(".."),
        )
        assertEquals(
            ValidationIssue.WORLD_NAME_TOO_LONG,
            ServerConfigValidator.validateWorldName("w".repeat(ServerConfigValidator.MAX_WORLD_NAME_LENGTH + 1)),
        )
        assertNull(ServerConfigValidator.validateWorldName("Main World"))
    }

    @Test
    fun seedIsOptionalButBounded() {
        assertNull(ServerConfigValidator.validateSeed(""))
        assertEquals(
            ValidationIssue.SEED_TOO_LONG,
            ServerConfigValidator.validateSeed("s".repeat(ServerConfigValidator.MAX_SEED_LENGTH + 1)),
        )
        assertEquals(
            ValidationIssue.SEED_INVALID,
            ServerConfigValidator.validateSeed("seed\nline"),
        )
    }

    @Test
    fun playersAndPortMustBeInRange() {
        assertNull(ServerConfigValidator.validateMaxPlayers(1))
        assertNull(ServerConfigValidator.validateMaxPlayers(255))
        assertEquals(ValidationIssue.MAX_PLAYERS_OUT_OF_RANGE, ServerConfigValidator.validateMaxPlayers(0))
        assertEquals(ValidationIssue.MAX_PLAYERS_OUT_OF_RANGE, ServerConfigValidator.validateMaxPlayers(256))

        assertNull(ServerConfigValidator.validatePort(1))
        assertNull(ServerConfigValidator.validatePort(65535))
        assertEquals(ValidationIssue.PORT_OUT_OF_RANGE, ServerConfigValidator.validatePort(0))
        assertEquals(ValidationIssue.PORT_OUT_OF_RANGE, ServerConfigValidator.validatePort(65536))
    }

    @Test
    fun invalidDraftCollectsAllIssues() {
        val issues = ServerConfigValidator.validate(
            ServerDraft(
                name = "",
                software = ServerSoftware.TERRARIA,
                worldName = "",
                maxPlayers = 0,
                port = 70000,
            ),
        )
        assertEquals(
            listOf(
                ValidationIssue.NAME_REQUIRED,
                ValidationIssue.WORLD_NAME_REQUIRED,
                ValidationIssue.MAX_PLAYERS_OUT_OF_RANGE,
                ValidationIssue.PORT_OUT_OF_RANGE,
            ),
            issues,
        )
    }
}
