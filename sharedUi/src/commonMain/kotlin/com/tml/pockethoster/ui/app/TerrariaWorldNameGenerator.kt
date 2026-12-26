package com.tml.pockethoster.ui.app

import kotlin.random.Random

/** Generates Terraria-style linked server and world names (matching the Create Server dice button). */
object TerrariaWorldNameGenerator {
    data class GeneratedNames(val serverName: String, val worldName: String)

    private val adjectives = listOf(
        "Celestial", "Moonlit", "Starlight", "Crimson", "Emerald", "Obsidian",
        "Hallowed", "Sunken", "Astral", "Cinder", "Frostpeak", "Solar",
        "Verdant", "Ancient", "Radiant", "Shadow", "Aether", "Crystal",
        "Prism", "Twilight", "Gilded", "Stormy",
    )
    private val nouns = listOf(
        "Citadel", "Sanctuary", "Hollow", "Spire", "Isles", "Refuge",
        "Bastion", "Grove", "Realm", "Frontier", "Haven", "Expanse",
        "Labyrinth", "Cove", "Keep", "Shrine", "Plateau", "Basin",
        "Outpost", "Dominion", "Vault", "Horizon",
    )

    fun generate(random: Random = Random.Default): GeneratedNames {
        val adj = adjectives[random.nextInt(adjectives.size)]
        val noun = nouns[random.nextInt(nouns.size)]
        val combined = "$adj $noun"
        return GeneratedNames(serverName = combined, worldName = combined)
    }
}
