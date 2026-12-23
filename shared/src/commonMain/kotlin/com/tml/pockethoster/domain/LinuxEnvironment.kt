package com.tml.pockethoster.domain

/**
 * The Linux ARM64 userland a server profile is meant to run in. Stored in the profile as
 * [storageKey], which matches the Installations component id of the distribution.
 */
enum class LinuxEnvironment(val storageKey: String) {
    DEBIAN_13("debian-13");

    companion object {
        /** The environment every server uses. */
        val DEFAULT = DEBIAN_13

        fun fromStorageKey(key: String?): LinuxEnvironment? = when (key?.trim()?.lowercase()) {
            // Ubuntu was removed: profiles saved with it move to Debian 13.
            "ubuntu-24.04" -> DEBIAN_13
            else -> entries.firstOrNull { it.storageKey == key }
        }
    }
}
