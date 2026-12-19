package com.tml.pockethoster.domain

/**
 * The Linux ARM64 userland a server profile is meant to run in. Stored in the profile as
 * [storageKey], which matches the Installations component id of the distribution.
 */
enum class LinuxEnvironment(val storageKey: String) {
    DEBIAN_13("debian-13"),
    UBUNTU_24_04("ubuntu-24.04");

    companion object {
        /** The environment a new server uses unless the user picks another one. */
        val DEFAULT = DEBIAN_13

        fun fromStorageKey(key: String?): LinuxEnvironment? = entries.firstOrNull { it.storageKey == key }
    }
}
