package com.tml.pockethoster.runtime

/** What pressing Start on a server should do, given what is installed. */
enum class StartGate {
    /** Start the server. */
    START,
    /** The Android CoreCLR runtime files are missing: show the install dialog again. */
    INSTALL_RUNTIME,
    /** The runtime files exist but the runtime does not load; show why. */
    RUNTIME_BROKEN,
    /** No tModLoader server package is installed: point to Installations. */
    INSTALL_TMODLOADER,
}

/** Pure decisions for the launch-time "Install required components" dialog. */
object CoreClrSetupPolicy {
    /**
     * Whether the required-components dialog is shown.
     *
     * While the runtime files are not detected the dialog is shown and cannot be dismissed, except
     * while a server is running (it is never shown then). [manualRequest] is a reinstall the user
     * asked for from Profile or the Workshop, which shows the dialog even when files exist.
     */
    fun shouldShowDialog(
        runtimeFilesDetected: Boolean,
        serverActive: Boolean,
        manualRequest: Boolean,
    ): Boolean {
        if (serverActive) return false
        return !runtimeFilesDetected || manualRequest
    }

    /** The dialog may only be closed by the user once the runtime files are on disk. */
    fun canDismiss(runtimeFilesDetected: Boolean, installing: Boolean): Boolean =
        runtimeFilesDetected && !installing

    fun startGate(
        isTModLoaderServer: Boolean,
        runtimeFilesDetected: Boolean,
        coreClrReady: Boolean,
        hasTModLoaderInstalled: Boolean,
    ): StartGate = when {
        !isTModLoaderServer -> StartGate.START
        !runtimeFilesDetected -> StartGate.INSTALL_RUNTIME
        !coreClrReady -> StartGate.RUNTIME_BROKEN
        !hasTModLoaderInstalled -> StartGate.INSTALL_TMODLOADER
        else -> StartGate.START
    }

    /** "31.0 MB" for a known byte count; null when the size is not known. */
    fun formatSize(bytes: Long?): String? {
        if (bytes == null || bytes <= 0L) return null
        val mb = bytes / (1024.0 * 1024.0)
        return String.format(java.util.Locale.US, "%.1f MB", mb)
    }
}
