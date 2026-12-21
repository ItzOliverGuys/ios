package com.tml.pockethoster.domain

import kotlin.random.Random

/**
 * Generates Terraria-style random names for new servers and worlds (e.g., "The Crimson Citadel",
 * "Hollow of Embers", "Moonlit Expanse") and safely maps server names to valid world names.
 *
 * Every generated name is guaranteed to satisfy both [ServerConfigValidator.validateName] and
 * [ServerConfigValidator.validateWorldName].
 */
object TerrariaNameGenerator {
    private val ADJECTIVES = listOf(
        "Ancient",
        "Ashen",
        "Astral",
        "Blighted",
        "Celestial",
        "Cobalt",
        "Crimson",
        "Crystalline",
        "Cursed",
        "Drifting",
        "Dusk",
        "Elder",
        "Emerald",
        "Enchanted",
        "Feral",
        "Forgotten",
        "Forsaken",
        "Frozen",
        "Gilded",
        "Gloom",
        "Hallowed",
        "Hidden",
        "Hollow",
        "Luminous",
        "Lunar",
        "Mistborn",
        "Moonlit",
        "Mythril",
        "Obsidian",
        "Radiant",
        "Ruined",
        "Sacred",
        "Scarlet",
        "Shadow",
        "Shattered",
        "Silent",
        "Silver",
        "Solar",
        "Starlit",
        "Stormy",
        "Sunken",
        "Twilight",
        "Verdant",
        "Whispering",
        "Wicked",
    )

    private val LOCATIONS = listOf(
        "Abyss",
        "Badlands",
        "Basin",
        "Bastion",
        "Blight",
        "Canopy",
        "Cavern",
        "Citadel",
        "Clearing",
        "Coast",
        "Crater",
        "Crossing",
        "Depths",
        "Dominion",
        "Expanse",
        "Frontier",
        "Glade",
        "Grove",
        "Haven",
        "Highlands",
        "Hollow",
        "Isles",
        "Jungle",
        "Keep",
        "Kingdom",
        "Labyrinth",
        "Marsh",
        "Mesa",
        "Outpost",
        "Peaks",
        "Plains",
        "Reach",
        "Realm",
        "Refuge",
        "Sanctuary",
        "Shores",
        "Spires",
        "Stronghold",
        "Tundra",
        "Vale",
        "Valley",
        "Wastes",
        "Wilds",
        "Woods",
    )

    private val NOUNS = listOf(
        "Ashes",
        "Beasts",
        "Blood",
        "Calamity",
        "Chaos",
        "Crystals",
        "Dawn",
        "Destiny",
        "Dragons",
        "Dreams",
        "Echoes",
        "Embers",
        "Eternity",
        "Fate",
        "Fury",
        "Ghosts",
        "Giants",
        "Glory",
        "Heroes",
        "Horizons",
        "Legends",
        "Light",
        "Madness",
        "Magic",
        "Mist",
        "Monsters",
        "Nightfall",
        "Oaths",
        "Ores",
        "Peril",
        "Relics",
        "Ruin",
        "Secrets",
        "Shadows",
        "Shards",
        "Slimes",
        "Souls",
        "Spirits",
        "Stars",
        "Storms",
        "Terrors",
        "Thorns",
        "Titans",
        "Treasures",
        "Wonder",
        "Wyverns",
    )

    /**
     * Produces a fresh Terraria-style world/server name, avoiding [exclude] when provided.
     */
    fun generate(exclude: String? = null, random: Random = Random.Default): String {
        val avoided = exclude?.trim()
        repeat(24) {
            val candidate = composeCandidate(random)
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

    /**
     * Converts a server name into a safe, matching world name by stripping path separators and
     * control characters so server and world names can stay linked cleanly.
     */
    fun sanitizeForWorldName(serverName: String): String {
        val cleaned = serverName
            .filterNot { it.isISOControl() || it == '/' || it == '\\' }
            .take(ServerConfigValidator.MAX_WORLD_NAME_LENGTH)
        val trimmed = cleaned.trim()
        return if (trimmed == "." || trimmed == "..") "" else cleaned
    }

    private fun composeCandidate(random: Random): String {
        val adj = ADJECTIVES[random.nextInt(ADJECTIVES.size)]
        val loc = LOCATIONS[random.nextInt(LOCATIONS.size)]
        val noun = NOUNS[random.nextInt(NOUNS.size)]
        return when (random.nextInt(5)) {
            0 -> "The $adj $loc"
            1 -> "$loc of $noun"
            2 -> "The $loc of $noun"
            3 -> "$adj $loc"
            else -> "The $adj $loc of $noun"
        }
    }
}
