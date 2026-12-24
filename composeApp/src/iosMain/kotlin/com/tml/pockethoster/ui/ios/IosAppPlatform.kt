@file:OptIn(ExperimentalForeignApi::class)

package com.tml.pockethoster.ui.ios

import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.engine.DarwinFs
import com.tml.pockethoster.engine.DarwinPaths
import com.tml.pockethoster.engine.DarwinServerStore
import com.tml.pockethoster.engine.IosFrpTunnel
import com.tml.pockethoster.engine.MonoHost
import com.tml.pockethoster.domain.FreeFrpRelay
import platform.Foundation.NSDate
import platform.Foundation.timeIntervalSinceNow
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import com.tml.pockethoster.storage.ServerStorageLayout
import com.tml.pockethoster.ui.app.AppPlatform
import com.tml.pockethoster.ui.app.ServerFileEntry
import com.tml.pockethoster.ui.app.TextFileResult
import com.tml.pockethoster.ui.app.WorldSnapshotInfo
import com.tml.pockethoster.ui.app.AUTO_SNAPSHOTS_KEPT
import com.tml.pockethoster.domain.TerrariaServerConfigText
import platform.Foundation.timeIntervalSince1970
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSString
import platform.Foundation.NSURL
import platform.Foundation.stringByResolvingSymlinksInPath
import platform.Foundation.stringByStandardizingPath
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIDocumentPickerDelegateProtocol
import platform.UIKit.UIDocumentPickerViewController
import platform.UIKit.UIViewController
import platform.UIKit.popoverPresentationController
import platform.UniformTypeIdentifiers.UTTypeFolder
import platform.UniformTypeIdentifiers.UTTypeItem
import platform.darwin.NSObject

/**
 * What iOS offers the shared UI. The Darwin engine runs vanilla Terraria inside the app, so there
 * is no tModLoader (no JIT), no force stop (no separate process) and no RAM allocation.
 *
 * Server profiles are saved by [DarwinServerStore] (Android's server.properties format) and each
 * server's files are in `Documents/tML Pocket Hoster/servers/<uuid>/`, which the Files app also
 * shows. The Files tab works on one server's folder at a time and never shows that path.
 */
class IosAppPlatform(private val paths: DarwinPaths) : AppPlatform {
    private val store = DarwinServerStore(paths)

    override val displayName: String = "iOS"
    override val tModLoaderSupported: Boolean = true
    override val forceStopSupported: Boolean = false
    override val memoryAllocationSupported: Boolean = true
    override val fileOperationsSupported: Boolean = true
    override val profilesPersisted: Boolean = true
    override val importExportSupported: Boolean = true

    /** Only when this build links the in-app frpc library (CI builds it into the IPA). */
    override val publicIpSupported: Boolean by lazy { IosFrpTunnel(paths).isAvailable }

    override fun testRelay(onDone: (Boolean, String) -> Unit) {
        MonoHost.startThread("relay-test") {
            val started = NSDate()
            val error = IosFrpTunnel.testRelay()
            val ms = (-started.timeIntervalSinceNow * 1000).toLong()
            val ok = error == null
            val message = if (ok) "${FreeFrpRelay.LABEL} answered in $ms ms" else "${FreeFrpRelay.LABEL}: $error"
            dispatch_async(dispatch_get_main_queue()) { onDone(ok, message) }
        }
    }

    override fun loadServers(): List<ServerConfig> = runCatching { store.load() }.getOrDefault(emptyList())

    override fun saveServer(server: ServerConfig): String? =
        runCatching { store.save(server) }.exceptionOrNull()?.let { it.message ?: "Could not save the server." }

    override fun deleteServer(serverId: String): String? =
        runCatching { store.delete(serverId) }.exceptionOrNull()?.let { it.message ?: "Could not delete the server." }

    override fun serverFolderEntries(serverId: String): List<ServerFileEntry> = listServerFolder(serverId, emptyList())

    override fun listServerFolder(serverId: String, path: List<String>): List<ServerFileEntry> {
        val dir = resolve(serverId, path) ?: return emptyList()
        if (!DarwinFs.isDirectory(dir)) return emptyList()
        return DarwinFs.list(dir)
            .filter { ServerStorageLayout.isSafeSegment(it) }
            .map { name ->
                val child = "$dir/$name"
                val isDir = DarwinFs.isDirectory(child)
                ServerFileEntry(
                    name = name,
                    isDirectory = isDir,
                    sizeBytes = if (isDir) null else DarwinFs.size(child),
                    childCount = if (isDir) DarwinFs.list(child).size else null,
                )
            }
            .sortedWith(compareByDescending<ServerFileEntry> { it.isDirectory }.thenBy { it.name.lowercase() })
    }

    override fun readTextFile(serverId: String, path: List<String>): TextFileResult {
        val file = resolve(serverId, path)?.takeIf { path.isNotEmpty() } ?: return TextFileResult.Failed("Invalid path")
        if (DarwinFs.isDirectory(file)) return TextFileResult.Failed("Not a file")
        val size = DarwinFs.size(file) ?: return TextFileResult.Failed("File not found")
        if (size > MAX_EDITABLE_BYTES) return TextFileResult.TooLarge(size, MAX_EDITABLE_BYTES)
        val bytes = DarwinFs.read(file) ?: return TextFileResult.Failed("Could not read the file")
        if (bytes.any { it == 0.toByte() }) return TextFileResult.NotText
        val text = runCatching { bytes.decodeToString(throwOnInvalidSequence = true) }.getOrNull()
            ?: return TextFileResult.NotText
        return TextFileResult.Text(text)
    }

    override fun writeTextFile(serverId: String, path: List<String>, text: String): String? {
        val file = resolve(serverId, path)?.takeIf { path.isNotEmpty() } ?: return "Invalid path"
        if (DarwinFs.isDirectory(file)) return "Not a file"
        return if (DarwinFs.write(file, text.encodeToByteArray())) null else "Could not save the file"
    }

    override fun createFolder(serverId: String, parent: List<String>, name: String): String? {
        ServerStorageLayout.fileNameProblem(name)?.let { return it }
        val dir = resolve(serverId, parent) ?: return "Invalid path"
        if (!DarwinFs.isDirectory(dir)) DarwinFs.mkdirs(dir)
        if (DarwinFs.exists("$dir/$name")) return "An item with that name already exists"
        return if (DarwinFs.mkdirs("$dir/$name")) null else "Could not create the folder"
    }

    override fun createTextFile(serverId: String, parent: List<String>, name: String): String? {
        ServerStorageLayout.fileNameProblem(name)?.let { return it }
        val dir = resolve(serverId, parent) ?: return "Invalid path"
        if (DarwinFs.exists("$dir/$name")) return "An item with that name already exists"
        return if (DarwinFs.write("$dir/$name", ByteArray(0))) null else "Could not create the file"
    }

    override fun renameItem(serverId: String, path: List<String>, newName: String): String? {
        if (path.isEmpty()) return "The server's folder can't be renamed here"
        ServerStorageLayout.fileNameProblem(newName)?.let { return it }
        val item = resolve(serverId, path) ?: return "Invalid path"
        if (!DarwinFs.exists(item)) return "Item not found"
        val target = item.substringBeforeLast('/') + "/" + newName
        if (newName == path.last()) return null
        if (DarwinFs.exists(target)) return "An item with that name already exists"
        return if (DarwinFs.move(item, target)) null else "Could not rename"
    }

    override fun deleteItem(serverId: String, path: List<String>): String? {
        if (path.isEmpty()) return "The server's folder can't be deleted here; delete the server instead"
        val item = resolve(serverId, path) ?: return "Invalid path"
        return if (DarwinFs.remove(item)) null else "Could not delete"
    }

    override fun importInto(serverId: String, parent: List<String>, onDone: (String?) -> Unit) {
        val dir = resolve(serverId, parent) ?: return onDone("Invalid path")
        DarwinFs.mkdirs(dir)
        val picker = UIDocumentPickerViewController(forOpeningContentTypes = listOf(UTTypeItem, UTTypeFolder), asCopy = true)
        picker.allowsMultipleSelection = true
        val delegate = ImportDelegate { urls ->
            pickerDelegate = null
            if (urls == null) return@ImportDelegate onDone(null)
            var failed = 0
            urls.forEach { url ->
                val source = url.path
                if (source == null) {
                    failed++
                    return@forEach
                }
                val name = source.substringAfterLast('/')
                val target = DarwinFs.uniqueChild(dir, name)
                if (!DarwinFs.move(source, target) && !DarwinFs.copy(source, target)) failed++
            }
            onDone(if (failed > 0) "$failed item(s) could not be imported" else null)
        }
        pickerDelegate = delegate
        picker.delegate = delegate
        if (!present(picker)) {
            pickerDelegate = null
            onDone("Could not open the file picker")
        }
    }

    override fun exportItem(serverId: String, path: List<String>, onDone: (String?) -> Unit) {
        val item = resolve(serverId, path)?.takeIf { path.isNotEmpty() && DarwinFs.exists(it) } ?: return onDone("Item not found")
        val sheet = UIActivityViewController(activityItems = listOf(NSURL.fileURLWithPath(item)), applicationActivities = null)
        val presenter = topViewController() ?: return onDone("Could not open the share sheet")
        // iPad shows the sheet as a popover, which needs an anchor.
        sheet.popoverPresentationController?.sourceView = presenter.view
        presenter.presentViewController(sheet, animated = true, completion = null)
        onDone(null)
    }

    // World snapshots: copies of the world's files (.wld, .twld and their .bak) in
    // <server>/WorldBackups/<createdMs>-<auto|manual>/, so the Files app shows them too.
    override val worldSnapshotsSupported: Boolean = true

    private fun snapshotsDir(serverId: String) = "${paths.serverDir(serverId)}/$SNAPSHOTS_DIR"

    private fun worldFiles(server: ServerConfig): List<String> {
        val base = TerrariaServerConfigText.worldFileName(server)
        return DarwinFs.list(paths.worldsDir(server.id)).filter { it.startsWith("$base.") }
    }

    override fun worldFileExists(server: ServerConfig): Boolean =
        DarwinFs.exists("${paths.worldsDir(server.id)}/${TerrariaServerConfigText.worldFileName(server)}.wld")

    override fun listWorldSnapshots(server: ServerConfig): List<WorldSnapshotInfo> {
        if (!ServerStorageLayout.isSafeSegment(server.id)) return emptyList()
        val dir = snapshotsDir(server.id)
        if (!DarwinFs.isDirectory(dir)) return emptyList()
        return DarwinFs.list(dir).mapNotNull { id ->
            val created = id.substringBefore('-').toLongOrNull() ?: return@mapNotNull null
            val folder = "$dir/$id"
            if (!DarwinFs.isDirectory(folder)) return@mapNotNull null
            val files = DarwinFs.list(folder)
            WorldSnapshotInfo(
                id = id,
                createdAtMs = created,
                automatic = id.endsWith("-auto"),
                sizeBytes = files.sumOf { DarwinFs.size("$folder/$it") ?: 0L },
                fileCount = files.size,
            )
        }.sortedByDescending { it.createdAtMs }
    }

    override fun createWorldSnapshot(server: ServerConfig, automatic: Boolean): String? {
        if (!ServerStorageLayout.isSafeSegment(server.id)) return "Invalid server"
        val files = worldFiles(server)
        if (files.isEmpty()) return "This world has not been generated yet. Start the server once first."
        val now = (NSDate().timeIntervalSince1970 * 1000).toLong()
        val id = "$now-${if (automatic) "auto" else "manual"}"
        val folder = "${snapshotsDir(server.id)}/$id"
        if (!DarwinFs.mkdirs(folder)) return "Could not create the backup folder"
        val worlds = paths.worldsDir(server.id)
        val failed = files.count { !DarwinFs.copy("$worlds/$it", "$folder/$it") }
        if (failed > 0) {
            DarwinFs.remove(folder)
            return "Could not copy the world files"
        }
        if (automatic) {
            listWorldSnapshots(server).filter { it.automatic }.drop(AUTO_SNAPSHOTS_KEPT)
                .forEach { DarwinFs.remove("${snapshotsDir(server.id)}/${it.id}") }
        }
        return null
    }

    override fun restoreWorldSnapshot(server: ServerConfig, snapshotId: String): String? {
        if (!ServerStorageLayout.isSafeSegment(server.id) || !ServerStorageLayout.isSafeSegment(snapshotId)) return "Invalid backup"
        val folder = "${snapshotsDir(server.id)}/$snapshotId"
        val files = DarwinFs.list(folder)
        if (files.isEmpty()) return "Backup not found"
        val worlds = paths.worldsDir(server.id)
        DarwinFs.mkdirs(worlds)
        // Keep what is being replaced as one more automatic backup, so a restore can be undone.
        if (worldFiles(server).isNotEmpty()) createWorldSnapshot(server, automatic = true)
        worldFiles(server).forEach { DarwinFs.remove("$worlds/$it") }
        val failed = files.count { !DarwinFs.copy("$folder/$it", "$worlds/$it") }
        return if (failed == 0) null else "Could not restore $failed file(s)"
    }

    override fun deleteWorldSnapshot(server: ServerConfig, snapshotId: String): String? {
        if (!ServerStorageLayout.isSafeSegment(server.id) || !ServerStorageLayout.isSafeSegment(snapshotId)) return "Invalid backup"
        return if (DarwinFs.remove("${snapshotsDir(server.id)}/$snapshotId")) null else "Could not delete the backup"
    }

    /** Not known yet: reading the Wi-Fi address needs network APIs this build does not use. */
    override fun lanEndpoint(port: Int): String? = null

    /**
     * The absolute path of [path] inside [serverId]'s folder, or null when any segment is unsafe or
     * the resolved path (symbolic links followed) would leave that folder.
     */
    private fun resolve(serverId: String, path: List<String>): String? {
        if (!ServerStorageLayout.isSafeSegment(serverId) || path.any { !ServerStorageLayout.isSafeSegment(it) }) return null
        val base = paths.serverDir(serverId)
        DarwinFs.mkdirs(base)
        val joined = (listOf(base) + path).joinToString("/")
        val realBase = canonical(base)
        val realParent = canonical(joined.substringBeforeLast('/'))
        val inside = joined == base || realParent == realBase || realParent.startsWith("$realBase/")
        if (!inside) return null
        // The last segment itself may not be a link out of the folder either.
        if (path.isNotEmpty() && DarwinFs.isSymlink(joined)) {
            val target = canonical(joined)
            if (target != realBase && !target.startsWith("$realBase/")) return null
        }
        return joined
    }

    @Suppress("CAST_NEVER_SUCCEEDS")
    private fun canonical(path: String): String =
        ((path as NSString).stringByResolvingSymlinksInPath as NSString).stringByStandardizingPath

    private var pickerDelegate: ImportDelegate? = null

    private fun present(controller: UIViewController): Boolean {
        val presenter = topViewController() ?: return false
        presenter.presentViewController(controller, animated = true, completion = null)
        return true
    }

    private fun topViewController(): UIViewController? {
        var top = UIApplication.sharedApplication.keyWindow?.rootViewController ?: return null
        while (true) top = top.presentedViewController ?: break
        return top
    }

    private class ImportDelegate(private val onPicked: (List<NSURL>?) -> Unit) : NSObject(), UIDocumentPickerDelegateProtocol {
        override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
            onPicked(didPickDocumentsAtURLs.filterIsInstance<NSURL>())
        }

        override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) {
            onPicked(null)
        }
    }

    private companion object {
        /** The same limit as Android's text editor (TextFiles.MAX_EDITABLE_BYTES). */
        const val MAX_EDITABLE_BYTES: Long = 2L * 1024 * 1024
        const val SNAPSHOTS_DIR = "WorldBackups"
    }
}
