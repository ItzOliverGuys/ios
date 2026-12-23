package com.tml.pockethoster.linux

/**
 * Builds sanitized Terraria / tModLoader server console commands for live player moderation.
 * Strips control characters and newlines so player names or messages cannot inject extra commands.
 */
object ServerPlayerActions {
    private fun sanitize(value: String): String =
        value
            .filterNot { it.isISOControl() }
            .trim()

    fun kickCommand(playerName: String, reason: String = ""): String? {
        val name = sanitize(playerName)
        if (name.isEmpty()) return null
        val cleanReason = sanitize(reason)
        return if (cleanReason.isEmpty()) "kick $name" else "kick $name $cleanReason"
    }

    fun banCommand(playerName: String): String? {
        val name = sanitize(playerName)
        if (name.isEmpty()) return null
        return "ban $name"
    }

    fun sayCommand(message: String): String? {
        val clean = sanitize(message)
        if (clean.isEmpty()) return null
        return "say $clean"
    }

    fun mentionPlayerCommand(playerName: String, message: String): String? {
        val name = sanitize(playerName)
        val clean = sanitize(message)
        if (name.isEmpty() || clean.isEmpty()) return null
        return "say @$name $clean"
    }
}
