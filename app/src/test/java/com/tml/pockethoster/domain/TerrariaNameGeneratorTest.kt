package com.tml.pockethoster.domain

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TerrariaNameGeneratorTest {
    @Test
    fun generatedNamesAlwaysPassServerAndWorldValidation() {
        val rng = Random(12345)
        val unique = mutableSetOf<String>()
        repeat(200) {
            val generated = TerrariaNameGenerator.generate(random = rng)
            assertNull("Server name invalid: $generated", ServerConfigValidator.validateName(generated))
            assertNull("World name invalid: $generated", ServerConfigValidator.validateWorldName(generated))
            unique.add(generated)
        }
        assertTrue("Expected high name variety, got ${unique.size}", unique.size > 150)
    }

    @Test
    fun generateAvoidsExcludedCurrentName() {
        val rng = Random(7)
        val first = TerrariaNameGenerator.generate(random = rng)
        repeat(20) {
            val next = TerrariaNameGenerator.generate(exclude = first, random = rng)
            assertNotEquals(first, next)
        }
    }

    @Test
    fun sanitizeForWorldNameStripsUnsafePathCharactersAndKeepsValidNames() {
        assertEquals("The Crimson Citadel", TerrariaNameGenerator.sanitizeForWorldName("The Crimson Citadel"))
        assertEquals("MyServerWorld", TerrariaNameGenerator.sanitizeForWorldName("My/Server\\World\n"))
        assertEquals("", TerrariaNameGenerator.sanitizeForWorldName(".."))
        assertEquals("", TerrariaNameGenerator.sanitizeForWorldName("."))
        val longName = "A".repeat(80)
        assertEquals(
            ServerConfigValidator.MAX_WORLD_NAME_LENGTH,
            TerrariaNameGenerator.sanitizeForWorldName(longName).length,
        )
    }
}
