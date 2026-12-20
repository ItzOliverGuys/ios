package com.tml.pockethoster.ui.model

import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.service.ServerRunState

/** Two-letter tile for a server, e.g. "Creative Hub" → "CH", "SMP Server" → "SM". */
object ServerInitials {
    fun of(name: String): String {
        val words = name.trim()
            .split(Regex("\\s+"))
            .map { word -> word.filter { it.isLetterOrDigit() } }
            .filter { it.isNotEmpty() }
        if (words.isEmpty()) return "?"
        val first = words.first()
        // An acronym ("SMP Server") or a single word: its own first two characters.
        val acronym = first.count { it.isUpperCase() } >= 2
        val letters = if (words.size == 1 || acronym) {
            first.take(2)
        } else {
            "${first.first()}${words[1].first()}"
        }
        return letters.uppercase()
    }
}

/** The status label on a Home server card. */
enum class ServerCardStatus {
    OFFLINE,
    STARTING,
    ONLINE,
    STOPPING,
    ;

    companion object {
        fun of(state: ServerRunState): ServerCardStatus = when (state) {
            ServerRunState.STOPPED, ServerRunState.ERROR -> OFFLINE
            ServerRunState.STARTING -> STARTING
            ServerRunState.RUNNING -> ONLINE
            ServerRunState.STOPPING -> STOPPING
        }
    }
}

/** An action in a server card's ⋮ sheet. Only actions the app can carry out are listed. */
enum class ServerMenuAction {
    /** Server details: console, mods, saved configuration. */
    DETAILS,
    DELETE,
}

object ServerCardMenu {
    fun actions(): List<ServerMenuAction> = listOf(ServerMenuAction.DETAILS, ServerMenuAction.DELETE)

    /** A server that is starting, running or stopping cannot be deleted from under itself. */
    fun enabled(action: ServerMenuAction, state: ServerRunState): Boolean = when (action) {
        ServerMenuAction.DETAILS -> true
        ServerMenuAction.DELETE -> state == ServerRunState.STOPPED || state == ServerRunState.ERROR
    }
}

/** A row of the Server settings screen; each opens its own page. */
enum class SettingsRow {
    GAMEPLAY,
    WORLD,
    MODS,
    SOFTWARE,
    PERFORMANCE,
    NETWORK,
}

enum class SettingsGroup { GAME, SERVER }

data class SettingsSection(val group: SettingsGroup, val rows: List<SettingsRow>)

object ServerSettingsLayout {
    /**
     * The grouped rows for a server. Mods only for software that loads mods. There is no
     * Maintenance group: backups and automation are not part of the app, so nothing is listed
     * that could not be used.
     */
    fun sections(software: ServerSoftware): List<SettingsSection> = listOf(
        SettingsSection(
            SettingsGroup.GAME,
            listOfNotNull(
                SettingsRow.GAMEPLAY,
                SettingsRow.WORLD,
                SettingsRow.MODS.takeIf { software.supportsMods },
            ),
        ),
        SettingsSection(
            SettingsGroup.SERVER,
            listOf(SettingsRow.SOFTWARE, SettingsRow.PERFORMANCE, SettingsRow.NETWORK),
        ),
    )

    /** ".NET 8" for "8.0.34", or the default .NET 8 when a profile has none saved. */
    fun dotnetMajor(runtime: String?): String =
        runtime?.trim()?.substringBefore('.')?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) } ?: "8"
}
