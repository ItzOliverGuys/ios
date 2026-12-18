package com.tml.pockethoster.domain

enum class ServerSoftware(val storageKey: String) {
    TERRARIA("terraria"),
    TMODLOADER("tmodloader");

    companion object {
        fun fromStorageKey(key: String): ServerSoftware? = entries.firstOrNull { it.storageKey == key }
    }
}
