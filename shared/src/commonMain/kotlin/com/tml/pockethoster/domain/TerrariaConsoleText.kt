package com.tml.pockethoster.domain

/** What vanilla Terraria's dedicated server prints, as far as every engine needs to know. */
object TerrariaConsoleText {
    private val READY = Regex("""^Listening on port \d+""")

    /**
     * True for the line vanilla Terraria prints once it listens: "Listening on port 7777"
     * (followed by "Type 'help' for a list of commands."). Older and newer versions print the
     * same text; a leading ": " prompt or byte-order marks are ignored.
     */
    fun isReadyLine(text: String): Boolean = READY.containsMatchIn(text.trim().trimStart('\uFEFF', ':', ' '))

    /** The console command that saves the world and shuts the server down. */
    const val EXIT_COMMAND = "exit"
}
