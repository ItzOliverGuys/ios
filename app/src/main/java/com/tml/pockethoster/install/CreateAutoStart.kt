package com.tml.pockethoster.install

/** What happens right after the Create wizard saved a new server. */
enum class AfterCreate {
    /** Start it the same way Start does (own tModLoader copy with progress, then launch) and open its Console. */
    START_AND_OPEN_CONSOLE,
    /** Linux components are missing: the launch dialog shows; copy tModLoader in the background. */
    SETUP_INCOMPLETE,
    /** No tModLoader package: the existing "install tModLoader" message shows. */
    TMODLOADER_MISSING,
    /** Another server is running (one runs at a time): copy in the background and open its Console. */
    OTHER_SERVER_RUNNING,
    /** Not a tModLoader server: nothing to start. */
    NOTHING,
}

object CreateAutoStart {
    /** Pure decision, so it is unit-tested; [startGate] is [LinuxSetup.startGate] for the new server. */
    fun decide(isTModLoaderServer: Boolean, startGate: LinuxStartGate, anotherServerActive: Boolean): AfterCreate = when {
        !isTModLoaderServer -> AfterCreate.NOTHING
        startGate == LinuxStartGate.INSTALL_COMPONENTS -> AfterCreate.SETUP_INCOMPLETE
        startGate == LinuxStartGate.INSTALL_TMODLOADER -> AfterCreate.TMODLOADER_MISSING
        anotherServerActive -> AfterCreate.OTHER_SERVER_RUNNING
        else -> AfterCreate.START_AND_OPEN_CONSOLE
    }
}
