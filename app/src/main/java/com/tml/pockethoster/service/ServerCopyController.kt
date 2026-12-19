package com.tml.pockethoster.service

import android.content.Context
import com.tml.pockethoster.data.ServerCopySpec
import com.tml.pockethoster.data.TmlServerCopier
import com.tml.pockethoster.install.ComponentId
import com.tml.pockethoster.install.InstallLayout
import com.tml.pockethoster.install.ManifestStore
import com.tml.pockethoster.install.VersionOrder
import java.io.File
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.runtime.TmlPackageManager
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** A copy of tModLoader (or vanilla Terraria's server files) into one server, as the UI shows it. */
sealed class ServerCopyStatus {
    data class Copying(val percent: Int) : ServerCopyStatus()
    data object Done : ServerCopyStatus()
    data class Failed(val message: String) : ServerCopyStatus()
}

/**
 * Copies the installed tModLoader into a newly created server's folder in the background (UI
 * process), with real progress. A server whose copy is missing or was interrupted gets it on its
 * first Start instead, in the server service (both sides use the same cross-process lock).
 */
object ServerCopyController {
    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "server-copy").apply { isDaemon = true } }
    private val _state = MutableStateFlow<Map<String, ServerCopyStatus>>(emptyMap())
    val state: StateFlow<Map<String, ServerCopyStatus>> = _state.asStateFlow()

    fun isCopying(serverId: String): Boolean = _state.value[serverId] is ServerCopyStatus.Copying

    fun start(context: Context, server: ServerConfig, onFinished: () -> Unit = {}) {
        if (isCopying(server.id)) return
        val app = context.applicationContext
        _state.update { it + (server.id to ServerCopyStatus.Copying(0)) }
        executor.execute {
            val result = runCatching {
                when (server.software) {
                    ServerSoftware.TMODLOADER -> {
                        val tml = TmlPackageManager(app).resolveTmlVersion(server.version)
                            ?: error("No tModLoader is installed")
                        TmlServerCopier(app.filesDir).copy(server.id, tml.versionTag, tml.installDir) { p ->
                            _state.update { it + (server.id to ServerCopyStatus.Copying(p.percent)) }
                        }
                    }
                    ServerSoftware.TERRARIA -> {
                        val installed = ManifestStore(InstallLayout(app.filesDir)).loadAll()
                            .filter { it.component == ComponentId.TERRARIA_SERVER && File(app.filesDir, it.relativePath).isDirectory }
                        val terraria = installed.firstOrNull { it.version == server.version }
                            ?: installed.maxWithOrNull { a, b -> VersionOrder.compare(a.version, b.version) }
                            ?: error("No Terraria server is installed")
                        TmlServerCopier(app.filesDir, spec = ServerCopySpec.TERRARIA)
                            .copy(server.id, terraria.version, File(app.filesDir, terraria.relativePath)) { p ->
                                _state.update { it + (server.id to ServerCopyStatus.Copying(p.percent)) }
                            }
                    }
                }
            }
            _state.update {
                it + (server.id to result.fold({ ServerCopyStatus.Done }, { e -> ServerCopyStatus.Failed(e.message ?: e.javaClass.simpleName) }))
            }
            onFinished()
        }
    }
}
