package com.tml.pockethoster.domain

/** The groups the serverconfig.txt editor shows its parameters in. */
enum class ServerConfigCategory(val label: String, val info: String) {
    WORLD(
        "World",
        "Extra world options. The world's name, size, difficulty and seed are set in World settings, " +
            "and the app writes them for you.",
    ),
    SERVER(
        "Server",
        "General server options. Max players, port, password and message of the day are set in General settings.",
    ),
    NETWORK(
        "Network",
        "How the server talks to players. The port and UPnP are managed by the app (UPnP is always off; " +
            "use Public IP for joins from outside your Wi-Fi).",
    ),
    SECURITY(
        "Security",
        "Cheat checks and bans. \"secure\" is the same setting as the Anti-cheat switch: Terraria turns it on " +
            "by default, this app keeps it off because heavy mods trip its \"Projectile spam\" kick.",
    ),
    PERFORMANCE(
        "Performance",
        "How hard the server works. Lower process priority keeps the phone responsive; slow liquids saves " +
            "CPU on worlds with a lot of flowing water and lava.",
    ),
    JOURNEY(
        "Journey Mode",
        "Who may use each Journey power. Only used by Journey worlds: 0 = locked for everyone, " +
            "1 = host only, 2 = every player.",
    ),
}

/** The value type of a serverconfig.txt parameter, with what the editor accepts for it. */
sealed class ServerConfigValueType {
    data class IntRange(val min: Int, val max: Int) : ServerConfigValueType()

    /** Written as 0 or 1. */
    data object Bool : ServerConfigValueType()

    /** One of [options] (value to label), in the order shown. */
    data class Choice(val options: List<Pair<String, String>>) : ServerConfigValueType()

    data class Text(val maxLength: Int = 200) : ServerConfigValueType()
}

data class ServerConfigParameter(
    val key: String,
    val label: String,
    val description: String,
    val category: ServerConfigCategory,
    /** What the server uses when the parameter is not set (for secure and priority: what this app writes). */
    val defaultValue: String,
    val type: ServerConfigValueType,
) {
    /** The label shown for [value]: an option's label, On/Off, or the value itself. */
    fun displayValue(value: String): String = when (type) {
        is ServerConfigValueType.Choice -> type.options.firstOrNull { it.first == value }?.let { "${it.second} ($value)" } ?: value
        ServerConfigValueType.Bool -> if (value == "1") "On (1)" else "Off (0)"
        else -> value.ifEmpty { "(empty)" }
    }

    /** Null when [value] is accepted, else why not. */
    fun validate(value: String): String? = when (type) {
        is ServerConfigValueType.IntRange -> {
            val n = value.trim().toIntOrNull()
            when {
                n == null -> "Enter a whole number"
                n !in type.min..type.max -> "Must be between ${type.min} and ${type.max}"
                else -> null
            }
        }
        ServerConfigValueType.Bool -> if (value == "0" || value == "1") null else "Must be 0 or 1"
        is ServerConfigValueType.Choice -> if (type.options.any { it.first == value }) null else "Pick one of the options"
        is ServerConfigValueType.Text -> when {
            value.trim().isEmpty() -> "Enter a value"
            value.length > type.maxLength -> "At most ${type.maxLength} characters"
            value.any { it.isISOControl() } -> "Must be one line"
            else -> null
        }
    }

    /** [value] as written to serverconfig.txt (numbers trimmed and normalized). */
    fun normalize(value: String): String = when (type) {
        is ServerConfigValueType.IntRange -> value.trim().toIntOrNull()?.toString() ?: value.trim()
        is ServerConfigValueType.Text -> value.trim()
        else -> value
    }
}

/**
 * The serverconfig.txt parameters the editor offers. Keys the app writes from its own settings
 * ([MANAGED_KEYS]) are deliberately absent so they cannot conflict with World/General settings.
 */
object ServerConfigParameters {
    /** serverconfig keys the app generates from its own settings; never stored in customConfig. */
    val MANAGED_KEYS: Set<String> = setOf(
        "world", "worldpath", "worldname", "autocreate", "seed", "difficulty", "maxplayers",
        "port", "password", "motd", "modpath", "upnp", "noupnp",
    )

    const val KEY_SECURE = "secure"
    const val KEY_PRIORITY = "priority"

    private val JOURNEY_LEVELS = listOf("0" to "Locked", "1" to "Host only", "2" to "Everyone")

    private fun journey(suffix: String, label: String, description: String) = ServerConfigParameter(
        key = "journeypermission_$suffix",
        label = label,
        description = description,
        category = ServerConfigCategory.JOURNEY,
        defaultValue = "2",
        type = ServerConfigValueType.Choice(JOURNEY_LEVELS),
    )

    val ALL: List<ServerConfigParameter> = listOf(
        ServerConfigParameter(
            key = "worldrollbackstokeep",
            label = "World backups to keep",
            description = "How many rolling .wld.bak backups Terraria keeps of the world each time it saves.",
            category = ServerConfigCategory.WORLD,
            defaultValue = "2",
            type = ServerConfigValueType.IntRange(0, 20),
        ),
        ServerConfigParameter(
            key = "language",
            label = "Server language",
            description = "Language of the server's console and the messages it sends to players.",
            category = ServerConfigCategory.SERVER,
            defaultValue = "en-US",
            type = ServerConfigValueType.Choice(
                listOf(
                    "en-US" to "English",
                    "de-DE" to "Deutsch",
                    "it-IT" to "Italiano",
                    "fr-FR" to "Français",
                    "es-ES" to "Español",
                    "ru-RU" to "Русский",
                    "zh-Hans" to "简体中文",
                    "pt-BR" to "Português (Brasil)",
                    "pl-PL" to "Polski",
                ),
            ),
        ),
        ServerConfigParameter(
            key = "npcstream",
            label = "NPC stream rate",
            description = "How often NPC updates are sent to players. Lower values cut enemy skipping but use more bandwidth; 0 turns streaming off.",
            category = ServerConfigCategory.NETWORK,
            defaultValue = "60",
            type = ServerConfigValueType.IntRange(0, 200),
        ),
        ServerConfigParameter(
            key = KEY_SECURE,
            label = "Anti-cheat",
            description = "Terraria's built-in cheat checks. Same as the Anti-cheat switch; can kick players for \"Projectile spam\" with heavy mods.",
            category = ServerConfigCategory.SECURITY,
            defaultValue = "0",
            type = ServerConfigValueType.Bool,
        ),
        ServerConfigParameter(
            key = "banlist",
            label = "Ban list file",
            description = "File the server reads and writes banned players to, relative to the server folder.",
            category = ServerConfigCategory.SECURITY,
            defaultValue = "banlist.txt",
            type = ServerConfigValueType.Text(maxLength = 120),
        ),
        ServerConfigParameter(
            key = KEY_PRIORITY,
            label = "Process priority",
            description = "Operating-system priority of the server process. Lower priority keeps the phone smoother while hosting.",
            category = ServerConfigCategory.PERFORMANCE,
            defaultValue = "1",
            type = ServerConfigValueType.Choice(
                listOf(
                    "0" to "Realtime",
                    "1" to "High",
                    "2" to "Above normal",
                    "3" to "Normal",
                    "4" to "Below normal",
                    "5" to "Idle",
                ),
            ),
        ),
        ServerConfigParameter(
            key = "slowliquids",
            label = "Slow liquids",
            description = "Updates water, lava, honey and shimmer less often to save CPU on liquid-heavy worlds.",
            category = ServerConfigCategory.PERFORMANCE,
            defaultValue = "0",
            type = ServerConfigValueType.Bool,
        ),
        journey("time_setfrozen", "Freeze time", "Stop the day/night cycle."),
        journey("time_setdawn", "Set time to dawn", "Jump the clock to 4:30 AM."),
        journey("time_setnoon", "Set time to noon", "Jump the clock to 12:00 PM."),
        journey("time_setdusk", "Set time to dusk", "Jump the clock to 7:30 PM."),
        journey("time_setmidnight", "Set time to midnight", "Jump the clock to 12:00 AM."),
        journey("godmode", "God mode", "Make a player immune to damage."),
        journey("wind_setstrength", "Wind strength", "Change how strong the wind blows."),
        journey("rain_setstrength", "Rain strength", "Change how hard it rains."),
        journey("time_setspeed", "Time speed", "Speed up time, up to 24x."),
        journey("rain_setfrozen", "Freeze rain", "Keep the current rain from changing."),
        journey("wind_setfrozen", "Freeze wind", "Keep the current wind from changing."),
        journey("increaseplacementrange", "Placement range", "Let a player place and mine blocks from farther away."),
        journey("setdifficulty", "Enemy difficulty", "Change the enemy difficulty slider for the world."),
        journey("biomespread_setfrozen", "Freeze biome spread", "Stop Corruption, Crimson and Hallow from spreading."),
        journey("setspawnrate", "Spawn rate", "Change how often enemies spawn."),
    )

    private val BY_KEY: Map<String, ServerConfigParameter> = ALL.associateBy { it.key }

    fun byKey(key: String): ServerConfigParameter? = BY_KEY[key]

    fun inCategory(category: ServerConfigCategory): List<ServerConfigParameter> = ALL.filter { it.category == category }

    /** Parameters matching [query] by label, key or description (case-insensitive); all for a blank query. */
    fun search(query: String, category: ServerConfigCategory? = null): List<ServerConfigParameter> {
        val q = query.trim().lowercase()
        return ALL.filter { p ->
            (category == null || p.category == category) &&
                (q.isEmpty() || q in p.label.lowercase() || q in p.key || q in p.description.lowercase())
        }
    }

    /**
     * The entries of [raw] that are catalog parameters with valid values, normalized, in catalog
     * order. Unknown keys, managed keys and `secure` (stored as [ServerAutomationConfig.antiCheat])
     * are dropped.
     */
    fun sanitize(raw: Map<String, String>): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (p in ALL) {
            if (p.key == KEY_SECURE) continue
            val value = raw[p.key] ?: continue
            val normalized = p.normalize(value)
            if (p.validate(normalized) == null) out[p.key] = normalized
        }
        return out
    }

    /**
     * The editor's view of [server]: its custom parameters plus `secure`, always present because it
     * mirrors the Anti-cheat switch (one source of truth: [ServerAutomationConfig.antiCheat]).
     */
    fun editorValues(server: ServerConfig): Map<String, String> {
        val out = LinkedHashMap(sanitize(server.customConfig))
        out[KEY_SECURE] = if (server.automation.antiCheat) "1" else "0"
        return out
    }

    /** True for parameters that mirror an app setting and so cannot be removed in the editor. */
    fun isLinked(key: String): Boolean = key == KEY_SECURE

    /**
     * [server] with the editor's [values] applied: `secure` goes to the Anti-cheat switch (absent
     * means off, the app's default) and every other valid entry to customConfig.
     */
    fun applyEditorValues(server: ServerConfig, values: Map<String, String>): ServerConfig {
        val antiCheat = values[KEY_SECURE] == "1"
        return server.copy(
            customConfig = sanitize(values),
            automation = server.automation.copy(antiCheat = antiCheat),
        )
    }
}
