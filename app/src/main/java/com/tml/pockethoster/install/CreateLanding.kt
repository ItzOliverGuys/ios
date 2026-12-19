package com.tml.pockethoster.install

/**
 * What happens right after the Create wizard saved a new server. Create never starts the server:
 * the world is generated on the first Start, so mods can be added before it exists.
 */
enum class AfterCreate {
    /** Copy the installed tModLoader into the new server's own folder (progress on its Home card). */
    COPY_TMODLOADER,
    /** No tModLoader package is installed: the existing "install tModLoader" message shows. */
    TMODLOADER_MISSING,
    /** Not a tModLoader server: nothing to copy. */
    NOTHING,
}

object CreateLanding {
    /**
     * Pure decision, so it is unit-tested. Whether the Linux components are installed or another
     * server is running does not matter here: nothing is started, and the copy needs neither.
     */
    fun decide(isTModLoaderServer: Boolean, hasTModLoaderInstalled: Boolean): AfterCreate = when {
        !isTModLoaderServer -> AfterCreate.NOTHING
        !hasTModLoaderInstalled -> AfterCreate.TMODLOADER_MISSING
        else -> AfterCreate.COPY_TMODLOADER
    }
}
