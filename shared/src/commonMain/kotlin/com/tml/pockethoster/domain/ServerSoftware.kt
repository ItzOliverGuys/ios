package com.tml.pockethoster.domain

enum class ServerSoftware(val storageKey: String) {
    TERRARIA("terraria"),
    TMODLOADER("tmodloader");

    /**
     * Whether servers running this software can load mods (.tmod files, Steam Workshop items).
     * Vanilla Terraria cannot, so every mod surface is hidden for it.
     */
    val supportsMods: Boolean
        get() = this == TMODLOADER

    /**
     * Whether the app can host this software with its Linux (PRoot) engine: tModLoader with .NET 8,
     * vanilla Terraria with the distribution's Mono.
     */
    val hostable: Boolean
        get() = true

    companion object {
        fun fromStorageKey(key: String): ServerSoftware? = entries.firstOrNull { it.storageKey == key }
    }
}
