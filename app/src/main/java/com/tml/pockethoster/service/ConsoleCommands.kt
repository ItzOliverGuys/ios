package com.tml.pockethoster.service

/** What the Console does with a line typed into its input. */
sealed class ConsoleCommandAction {
    /** Send the line to the server's stdin unchanged. */
    data class SendToServer(val line: String) : ConsoleCommandAction()

    /** Start the selected server (typed `start` while it is stopped or errored). */
    data object StartServer : ConsoleCommandAction()

    /** Save, stop and start the running server again (typed `restart` while it runs). */
    data object RestartServer : ConsoleCommandAction()

    /** Nothing reaches the server; show this app message in the console instead. */
    data class Hint(val message: String) : ConsoleCommandAction()

    data object Ignore : ConsoleCommandAction()
}

/**
 * Decides which Console lines the app handles itself. tModLoader/Terraria servers have no
 * `start` or `restart` command, so:
 *  - `start` starts the server only when it is stopped (or errored); while a server runs it is
 *    passed to stdin like any other line;
 *  - `restart` restarts the server only while it runs, unless the server itself reported a
 *    restart command ([serverHasRestartCommand]), in which case it is passed through; while the
 *    server is stopped it shows a short hint and nothing is sent.
 * Everything else goes to stdin while the server runs. Pure, so it is unit-tested.
 */
object ConsoleCommands {
    const val APP_PREFIX = "[Pocket Hoster]"

    const val HINT_RESTART_STOPPED = "$APP_PREFIX The server is not running. Type start (or press Start) to start it."
    const val HINT_NOT_RUNNING = "$APP_PREFIX The server is not running, so commands cannot be sent. Type start to start it."
    const val HINT_OTHER_RUNNING = "$APP_PREFIX Another server is running. Stop it first; one server runs at a time."
    const val HINT_BUSY = "$APP_PREFIX The server is changing state. Wait for it to finish, or use Force stop."

    fun interpret(
        input: String,
        state: ServerRunState,
        isSelectedServerActive: Boolean,
        serverHasRestartCommand: Boolean = false,
    ): ConsoleCommandAction {
        val line = input.trim()
        if (line.isEmpty()) return ConsoleCommandAction.Ignore
        val word = line.lowercase()
        val running = isSelectedServerActive && state == ServerRunState.RUNNING
        val busy = isSelectedServerActive && (state == ServerRunState.STARTING || state == ServerRunState.STOPPING)
        val stopped = !running && !busy
        return when {
            word == "start" && stopped -> ConsoleCommandAction.StartServer
            word == "restart" && running && !serverHasRestartCommand -> ConsoleCommandAction.RestartServer
            word == "restart" && stopped -> ConsoleCommandAction.Hint(HINT_RESTART_STOPPED)
            running -> ConsoleCommandAction.SendToServer(line)
            // While starting, tModLoader already reads stdin, so commands still reach it.
            isSelectedServerActive && state == ServerRunState.STARTING && word != "start" && word != "restart" ->
                ConsoleCommandAction.SendToServer(line)
            busy -> ConsoleCommandAction.Hint(HINT_BUSY)
            else -> ConsoleCommandAction.Hint(HINT_NOT_RUNNING)
        }
    }

    /**
     * True when a server's own `help` output lists a `restart` command (a line starting with
     * "restart"), which then takes precedence over the app's restart.
     */
    fun reportsRestartCommand(outputLine: String): Boolean {
        val t = outputLine.trim().trimStart(':', ' ').lowercase()
        return t == "restart" || t.startsWith("restart ") || t.startsWith("restart\t") || t.startsWith("restart -")
    }
}

/** Rules for server output shown in the Console. Pure, so it is unit-tested. */
object ConsoleOutput {
    private val PROGRESS = Regex("""^\d{1,3}(\.\d)?% - .* - \d{1,3}(\.\d)?%$""")

    /**
     * World generation prints one line per 0.1 % ("12.0% - Generating world terrain - 45.3%").
     * Such a line replaces the previous one when that one was also a progress line, so the
     * Console keeps the real latest value instead of thousands of lines. The log file keeps all.
     */
    fun isProgressLine(text: String): Boolean = PROGRESS.matches(text.trim())

    /** tModLoader prints this once the server listens and accepts commands. */
    fun isServerStartedLine(text: String): Boolean = text.trim().trimStart(':', ' ') == "Server started"
}
