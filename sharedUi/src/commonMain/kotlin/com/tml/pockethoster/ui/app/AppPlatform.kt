package com.tml.pockethoster.ui.app

/**
 * What the shared app shell ([PocketHosterApp]) needs from the platform beyond the [Engine]:
 * which features exist there and read access to a server's own folder. Each app passes its own;
 * a feature a platform lacks is shown with the same UI, disabled, with an honest note.
 */
interface AppPlatform {
    /** Shown in notes, e.g. "iOS". */
    val displayName: String

    /** tModLoader servers (and with them mods and the Steam Workshop). */
    val tModLoaderSupported: Boolean

    /** Killing a server that won't stop (impossible when it runs inside the app's own process). */
    val forceStopSupported: Boolean

    /** Choosing a server's RAM allocation. */
    val memoryAllocationSupported: Boolean

    /** File operations in Files beyond listing the server's own folder. */
    val fileOperationsSupported: Boolean

    /** Whether server profiles survive an app restart. */
    val profilesPersisted: Boolean

    /**
     * The entries of [serverId]'s own folder (worlds, its server config), never the app's
     * internal layout: callers show them under the server's name only.
     */
    fun serverFolderEntries(serverId: String): List<ServerFileEntry>

    /** The address players on the same Wi-Fi use for [port], when the platform knows it. */
    fun lanEndpoint(port: Int): String?
}

/** One entry of a server's folder, by name only. */
data class ServerFileEntry(
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long?,
    /** For a folder: what it holds, one level down. */
    val children: List<ServerFileEntry> = emptyList(),
)
