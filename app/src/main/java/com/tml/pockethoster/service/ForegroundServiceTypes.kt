package com.tml.pockethoster.service

/**
 * Which foreground-service type each service passes to startForeground, by Android version,
 * and how a refusal is reported. Pure, so it is unit-tested.
 *
 * The server host must not be dataSync: Android 15+ caps dataSync at 6 hours a day and then
 * refuses startForeground ("Time limit already exhausted for foreground service type dataSync").
 * A user-started dedicated game server is specialUse (Android 14+), which has no time limit.
 */
object ForegroundServiceTypes {
    /** ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC (API 29). */
    const val DATA_SYNC = 0x00000001

    /** ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE (API 34). */
    const val SPECIAL_USE = 0x40000000

    private const val API_Q = 29
    private const val API_UPSIDE_DOWN_CAKE = 34

    /**
     * Type for the server host (and any other long-running user-started service). Null below
     * Android 14: startForeground(id, notification) without a type, which takes the manifest's.
     */
    fun forServerHost(sdkInt: Int): Int? = if (sdkInt >= API_UPSIDE_DOWN_CAKE) SPECIAL_USE else null

    /** Type for InstallService (downloads): dataSync from Android 10, untyped before. */
    fun forInstall(sdkInt: Int): Int? = if (sdkInt >= API_Q) DATA_SYNC else null

    /**
     * Whether [error] from startForeground means Android refused the foreground service
     * (ForegroundServiceStartNotAllowedException is an IllegalStateException; a missing or
     * mismatched type permission is a SecurityException or IllegalArgumentException).
     */
    fun isRefusal(error: Throwable): Boolean =
        error is IllegalStateException || error is SecurityException || error is IllegalArgumentException

    /** The Console / UI line for a refused server service. */
    fun serverRefusalMessage(error: Throwable): String {
        val reason = error.message?.trim()?.takeIf { it.isNotEmpty() } ?: error.javaClass.simpleName
        return "Android refused to start the server service: $reason"
    }
}
