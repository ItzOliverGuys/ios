package com.tml.pockethoster.ui.app

import com.tml.pockethoster.domain.ServerConfig

/**
 * What the shared app shell ([PocketHosterApp]) needs from the platform beyond the [Engine]:
 * which features exist there, where server profiles are saved, and access to a server's own
 * folder. Each app passes its own; a feature a platform lacks is shown with the same UI,
 * disabled, with an honest note.
 *
 * File paths are lists of names below one server's own folder ([serverId]); an empty list is the
 * server's folder itself. Implementations must confine every operation to that folder, and the UI
 * never shows the app's internal layout (the servers folder, server ids).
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

    /** Public IP through the freefrp.com relay (frpc runs inside the app). */
    val publicIpSupported: Boolean get() = false

    /** Test Relay Connection: a short TCP check of the relay; [onDone] gets (reachable, message) on the main thread. */
    fun testRelay(onDone: (Boolean, String) -> Unit) = onDone(false, "Not available on $displayName.")

    /** Import from and export to other apps (the system file picker and share sheet). */
    val importExportSupported: Boolean get() = false

    /**
     * The entries of [serverId]'s own folder (worlds, its server config), never the app's
     * internal layout: callers show them under the server's name only.
     */
    fun serverFolderEntries(serverId: String): List<ServerFileEntry>

    /** The address players on the same Wi-Fi use for [port], when the platform knows it. */
    fun lanEndpoint(port: Int): String?

    /** The saved server profiles, newest first. */
    fun loadServers(): List<ServerConfig> = emptyList()

    /** Saves a new or edited profile. Returns why it failed, or null when it was saved. */
    fun saveServer(server: ServerConfig): String? = null

    /** Deletes a server's files and its profile. Returns why it failed, or null. */
    fun deleteServer(serverId: String): String? = null

    /** The entries of the folder at [path] inside [serverId]'s folder, folders first. */
    fun listServerFolder(serverId: String, path: List<String>): List<ServerFileEntry> =
        if (path.isEmpty()) serverFolderEntries(serverId) else emptyList()

    /** Reads a file for the text viewer and editor. */
    fun readTextFile(serverId: String, path: List<String>): TextFileResult =
        TextFileResult.Failed("Not available on $displayName yet.")

    /** Replaces a text file's contents atomically. Returns why it failed, or null. */
    fun writeTextFile(serverId: String, path: List<String>, text: String): String? = "Not available on $displayName yet."

    /** Creates a folder named [name] in [parent]. Never overwrites. Returns why it failed, or null. */
    fun createFolder(serverId: String, parent: List<String>, name: String): String? = "Not available on $displayName yet."

    /** Creates an empty file named [name] in [parent]. Never overwrites. Returns why it failed, or null. */
    fun createTextFile(serverId: String, parent: List<String>, name: String): String? = "Not available on $displayName yet."

    /** Renames the item at [path] (not the server's folder itself). Never overwrites. */
    fun renameItem(serverId: String, path: List<String>, newName: String): String? = "Not available on $displayName yet."

    /** Deletes the item at [path] and everything in it (not the server's folder itself). */
    fun deleteItem(serverId: String, path: List<String>): String? = "Not available on $displayName yet."

    /** Lets the user pick files from other apps and copies them into [parent]. [onDone] gets an error or null. */
    fun importInto(serverId: String, parent: List<String>, onDone: (String?) -> Unit) = onDone("Not available on $displayName yet.")

    /** Offers the item at [path] to other apps (share sheet / Save to Files). [onDone] gets an error or null. */
    fun exportItem(serverId: String, path: List<String>, onDone: (String?) -> Unit) = onDone("Not available on $displayName yet.")
}

/** One entry of a server's folder, by name only. */
data class ServerFileEntry(
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long?,
    /** For a folder: what it holds, one level down. */
    val children: List<ServerFileEntry> = emptyList(),
    /** For a folder: how many items it holds, when known. */
    val childCount: Int? = null,
)

/** What reading a file for the text editor found. */
sealed class TextFileResult {
    data class Text(val text: String) : TextFileResult()

    /** Larger than the editor opens ([limitBytes]). */
    data class TooLarge(val sizeBytes: Long, val limitBytes: Long) : TextFileResult()

    /** Not UTF-8 text (a world file, an image…). */
    data object NotText : TextFileResult()

    data class Failed(val reason: String) : TextFileResult()
}
