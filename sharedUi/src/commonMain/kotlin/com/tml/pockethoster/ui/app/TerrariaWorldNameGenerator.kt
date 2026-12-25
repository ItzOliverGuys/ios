package com.tml.pockethoster.ui.app

import com.tml.pockethoster.domain.ServerConfigValidator
import kotlin.random.Random

/**
 * Generates Terraria-style random server/world names across Android, iOS, and PC, and keeps linked
 * server names safe as world filenames.
 */
object TerrariaWorldNameGenerator {
    private val ADJECTIVES = listOf(
        "Ancient", "Ashen", "Astral", "Blighted", "Celestial", "Cobalt", "Crimson", "Crystalline",
        "Cursed", "Drifting", "Dusk", "Elder", "Emerald", "Enchanted", "Feral", "Forgotten",
        "Forsaken", "Frozen", "Gilded", "Gloom", "Hallowed", "Hidden", "Hollow", "Luminous",
        "Lunar", "Mistborn", "Moonlit", "Mythril", "Obsidian", "Radiant", "Ruined", "Sacred",
        "Scarlet", "Shadow", "Shattered", "Silent", "Silver", "Solar", "Starlit", "Stormy",
        "Sunken", "Twilight", "Verdant", "Whispering", "Wicked",
    )

    private val LOCATIONS = listOf(
        "Abyss", "Badlands", "Basin", "Bastion", "Blight", "Canopy", "Cavern", "Citadel",
        "Clearing", "Coast", "Crater", "Crossing", "Depths", "Dominion", "Expanse", "Frontier",
        "Glade", "Grove", "Haven", "Highlands", "Hollow", "Isles", "Jungle", "Keep",
        "Kingdom", "Labyrinth", "Marsh", "Mesa", "Outpost", "Peaks", "Plains", "Reach",
        "Realm", "Refuge", "Sanctuary", "Shores", "Spires", "Stronghold", "Tundra", "Vale",
        "Valley", "Wastes", "Wilds", "Woods",
    )

    private val NOUNS = listOf(
        "Ashes", "Beasts", "Blood", "Calamity", "Chaos", "Crystals", "Dawn", "Destiny",
        "Dragons", "Dreams", "Echoes", "Embers", "Eternity", "Fate", "Fury", "Ghosts",
        "Giants", "Glory", "Heroes", "Horizons", "Legends", "Light", "Madness", "Magic",
        "Mist", "Monsters", "Nightfall", "Oaths", "Ores", "Peril", "Relics", "Ruin",
        "Secrets", "Shadows", "Shards", "Slimes", "Souls", "Spirits", "Stars", "Storms",
        "Terrors", "Thorns", "Titans", "Treasures", "Wonder", "Wyverns",
    )

    fun generate(exclude: String? = null, random: Random = Random.Default): String {
        val avoided = exclude?.trim()
        repeat(24) {
            val adj = ADJECTIVES[random.nextInt(ADJECTIVES.size)]
            val loc = LOCATIONS[random.nextInt(LOCATIONS.size)]
            val noun = NOUNS[random.nextInt(NOUNS.size)]
            val candidate = when (random.nextInt(5)) {
                0 -> "The $adj $loc"
                1 -> "$loc of $noun"
                2 -> "The $loc of $noun"
                3 -> "$adj $loc"
                else -> "The $adj $loc of $noun"
            }
            if (candidate.length <= ServerConfigValidator.MAX_WORLD_NAME_LENGTH &&
                ServerConfigValidator.validateName(candidate) == null &&
                ServerConfigValidator.validateWorldName(candidate) == null &&
                !candidate.equals(avoided, ignoreCase = true)
            ) {
                return candidate
            }
        }
        return "The Hallowed Realm"
    }

    fun sanitizeForWorldName(serverName: String): String {
        val cleaned = serverName
            .filterNot { it.isISOControl() || it == '/' || it == '\\' }
            .take(ServerConfigValidator.MAX_WORLD_NAME_LENGTH)
        val trimmed = cleaned.trim()
        return if (trimmed == "." || trimmed == "..") "" else cleaned
    }
}
