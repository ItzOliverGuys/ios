package com.tml.pockethoster.install

import com.tml.pockethoster.domain.ServerSoftware

/**
 * What happens right after the Create wizard saved a new server. Create never starts the server:
 * the world is generated on the first Start, so mods can be added before it exists.
 */
enum class AfterCreate {
    /** Copy the installed tModLoader into the new server's own folder (progress on its Home card). */
    COPY_TMODLOADER,
    /** No tModLoader package is installed: the existing "install tModLoader" message shows. */
    TMODLOADER_MISSING,
    /** Copy the installed Terraria server files into the new vanilla server's own folder. */
    COPY_TERRARIA,
    /** Nothing to copy. */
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

    /**
     * A vanilla Terraria server gets the installed server files copied in when its version is
     * installed (the wizard only offers installed versions); otherwise the first Start copies them.
     */
    fun decideFor(
        software: ServerSoftware,
        hasTModLoaderInstalled: Boolean,
        hasTerrariaInstalled: Boolean,
        /**
         * True while the Create wizard's background install of this software's server files is
         * still running: no "install tModLoader" message then, the first Start copies it in.
         */
        softwareInstalling: Boolean = false,
    ): AfterCreate = when (software) {
        ServerSoftware.TMODLOADER ->
            if (!hasTModLoaderInstalled && softwareInstalling) AfterCreate.NOTHING else decide(true, hasTModLoaderInstalled)
        ServerSoftware.TERRARIA -> if (hasTerrariaInstalled) AfterCreate.COPY_TERRARIA else AfterCreate.NOTHING
    }
}
