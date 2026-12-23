package com.tml.pockethoster.runtime

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import com.tml.pockethoster.install.NotificationSpec
import com.tml.pockethoster.install.ParallelQueue
import com.tml.pockethoster.install.PhasedProgress
import com.tml.pockethoster.install.UpdateThrottle
import com.tml.pockethoster.service.InstallNotifications
import com.tml.pockethoster.service.WorkshopDownloadService
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

/**
 * Process-wide Steam Workshop download queue. Downloads run side by side, at most
 * [MAX_CONCURRENT] at once (the rest wait as "Queued"), in an app-wide scope rather than a
 * screen's, while [WorkshopDownloadService] keeps the process in the foreground. Each download
 * has its own notification (own id), updated in place about once a second; a finished one is
 * removed, a failed one shows a short note that dismisses itself.
 *
 * Installing a downloaded payload writes the shared mod library and the servers' mod memory,
 * so that step runs one at a time ([installLock]) even while downloads overlap.
 */
object WorkshopDownloads {
    const val MAX_CONCURRENT = ParallelQueue.DEFAULT_MAX_CONCURRENT
    private const val NOTIFICATION_ID_BASE = 7_100
    private const val UI_INTERVAL_MILLIS = 200L
    private const val NOTIFICATION_INTERVAL_MILLIS = 1_000L

    enum class Phase(val label: String) { QUEUED("Queued"), DOWNLOADING("Downloading"), INSTALLING("Installing") }

    data class Request(
        val appId: Int,
        val itemId: String,
        val title: String,
        /** Target server for Terraria worlds/packs; null for the shared mod library. */
        val serverId: String?,
        val serverName: String?,
        val isPlugin: Boolean,
        /** Dependencies to fetch first (already filtered to the ones not installed). */
        val dependencyIds: List<String> = emptyList(),
    )

    data class Download(
        val key: String,
        val request: Request,
        val notificationId: Int,
        val phase: Phase,
        /** One short line, e.g. "Dependency 1/2 · 4.1 MB of 9.8 MB". */
        val status: String,
        /** 0..1 across the dependencies and the item; never goes backwards. */
        val progress: Float,
        /** False until the bridge reports a percentage. */
        val progressKnown: Boolean,
    ) {
        val title: String get() = request.title.ifBlank { "Workshop item ${request.itemId}" }
    }

    data class Result(val request: Request, val success: Boolean, val message: String)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val slots = Semaphore(MAX_CONCURRENT)
    private val installLock = Mutex()
    private val ids = AtomicInteger(NOTIFICATION_ID_BASE)
    private val throttleLock = Any()
    private val uiThrottle = UpdateThrottle(UI_INTERVAL_MILLIS)
    private val notifyThrottle = UpdateThrottle(NOTIFICATION_INTERVAL_MILLIS)

    /** Latest state of every download, including updates held back by the UI throttle. */
    private val latest = java.util.concurrent.ConcurrentHashMap<String, Download>()

    private val _active = MutableStateFlow<Map<String, Download>>(emptyMap())

    /** Queued and running downloads in the order they were started (throttled to ~5 updates/s). */
    val active: StateFlow<Map<String, Download>> = _active.asStateFlow()

    private val _results = MutableSharedFlow<Result>(extraBufferCapacity = 32)

    /** Each download's outcome, once. */
    val results: SharedFlow<Result> = _results.asSharedFlow()

    fun key(appId: Int, itemId: String): String = "$appId:$itemId"

    fun isActive(appId: Int, itemId: String): Boolean = latest.containsKey(key(appId, itemId))

    /** Starts [request]; false when that item is already queued or downloading. */
    fun enqueue(context: Context, request: Request): Boolean {
        val app = context.applicationContext
        val key = key(request.appId, request.itemId)
        val download = Download(key, request, ids.incrementAndGet(), Phase.QUEUED, Phase.QUEUED.label, 0f, false)
        if (latest.putIfAbsent(key, download) != null) return false
        _active.update { it + (key to download) }
        WorkshopDownloadService.start(app)
        notify(app, download)
        scope.launch { slots.withPermit { run(app, key) } }
        return true
    }

    /** The notification a download shows now (the service also uses it for its foreground). */
    fun notificationFor(context: Context, download: Download): Notification =
        InstallNotifications.build(context, spec(download))

    private fun spec(d: Download): NotificationSpec = NotificationSpec(
        notificationId = d.notificationId,
        jobId = InstallNotifications.WORKSHOP_JOB_PREFIX + d.key,
        title = "${d.phase.label} ${d.title}",
        text = if (d.progressKnown) "${PhasedProgress.percent(d.progress.toDouble())}% · ${d.status}" else d.status,
        showProgress = true,
        progress = (d.progress * NotificationSpec.PROGRESS_MAX).toInt().coerceIn(0, NotificationSpec.PROGRESS_MAX),
        indeterminate = !d.progressKnown || d.phase == Phase.INSTALLING,
        ongoing = true,
        autoCancel = false,
        actions = emptyList(),
    )

    private suspend fun run(context: Context, key: String) {
        val request = latest[key]?.request ?: return
        val steps = request.dependencyIds.size + 1
        try {
            val messages = mutableListOf<String>()
            request.dependencyIds.forEachIndexed { index, depId ->
                val label = "Dependency ${index + 1}/${request.dependencyIds.size}"
                update(context, key, Phase.DOWNLOADING, "$label · connecting", index.toFloat() / steps, known = false)
                val dl = WorkshopBridgeClient.download(context, WorkshopBridgeClient.APP_TMODLOADER, depId) { msg, pct ->
                    val fraction = if (pct >= 0) (index + (pct / 100f).coerceIn(0f, 1f)) / steps else null
                    update(context, key, Phase.DOWNLOADING, "$label · $msg", fraction, known = pct >= 0)
                }
                update(context, key, Phase.INSTALLING, "$label · installing", (index + 1f) / steps, known = true)
                val res = installLock.withLock {
                    WorkshopContentInstaller.installForServer(
                        context = context,
                        filesDir = context.filesDir,
                        serverId = request.serverId,
                        download = dl,
                        isPlugin = false,
                        autoEnable = false,
                    )
                }
                messages += res.summaryMessage
            }
            val base = request.dependencyIds.size
            update(context, key, Phase.DOWNLOADING, "Connecting to Steam Workshop…", base.toFloat() / steps, known = false)
            val main = WorkshopBridgeClient.download(context, request.appId, request.itemId) { msg, pct ->
                val fraction = if (pct >= 0) (base + (pct / 100f).coerceIn(0f, 1f)) / steps else null
                update(context, key, Phase.DOWNLOADING, msg, fraction, known = pct >= 0)
            }
            update(context, key, Phase.INSTALLING, "Installing", 1f, known = true)
            val res = installLock.withLock {
                WorkshopContentInstaller.installForServer(
                    context = context,
                    filesDir = context.filesDir,
                    serverId = request.serverId,
                    download = main,
                    isPlugin = request.isPlugin,
                    autoEnable = false,
                )
            }
            messages += res.summaryMessage
            finish(context, key, Result(request, true, messages.last()))
        } catch (e: CancellationException) {
            finish(context, key, Result(request, false, "Download stopped"))
            throw e
        } catch (e: Throwable) {
            finish(context, key, Result(request, false, "Download failed: ${e.message ?: e.javaClass.simpleName}"))
        }
    }

    private fun update(context: Context, key: String, phase: Phase, status: String, fraction: Float?, known: Boolean) {
        var next: Download? = null
        var phaseChanged = false
        latest.computeIfPresent(key) { _, d ->
            phaseChanged = d.phase != phase
            d.copy(
                phase = phase,
                status = status.lineSequence().firstOrNull().orEmpty().trim(),
                progress = maxOf(d.progress, fraction ?: d.progress).coerceIn(0f, 1f),
                progressKnown = d.progressKnown || known,
            ).also { next = it }
        }
        val d = next ?: return
        val now = System.nanoTime() / 1_000_000
        val (toUi, toNotification) = synchronized(throttleLock) {
            uiThrottle.allow(key, now, phaseChanged) to notifyThrottle.allow(key, now, phaseChanged)
        }
        if (toUi) _active.update { m -> if (m.containsKey(key)) m + (key to d) else m }
        if (toNotification) notify(context, d)
    }

    private fun finish(context: Context, key: String, result: Result) {
        val d = latest.remove(key)
        synchronized(throttleLock) {
            uiThrottle.forget(key)
            notifyThrottle.forget(key)
        }
        _active.update { it - key }
        if (d != null) {
            // Move the service's foreground off this notification (or stop it) first.
            WorkshopDownloadService.onDownloadFinished(d.notificationId)
            val nm = context.getSystemService(NotificationManager::class.java)
            if (result.success) {
                nm?.cancel(d.notificationId)
            } else if (InstallNotifications.canPost(context)) {
                val failure = NotificationSpec(
                    notificationId = d.notificationId,
                    jobId = InstallNotifications.WORKSHOP_JOB_PREFIX + key,
                    title = "Could not download ${d.title}",
                    text = result.message,
                    showProgress = false,
                    progress = 0,
                    indeterminate = false,
                    ongoing = false,
                    autoCancel = true,
                    actions = emptyList(),
                    isFailure = true,
                    timeoutAfterMillis = NotificationSpec.FAILURE_TIMEOUT_MILLIS,
                )
                nm?.notify(d.notificationId, InstallNotifications.build(context, failure))
            } else {
                nm?.cancel(d.notificationId)
            }
        }
        _results.tryEmit(result)
    }

    private fun notify(context: Context, d: Download) {
        if (!InstallNotifications.canPost(context)) return
        if (!latest.containsKey(d.key)) return
        context.getSystemService(NotificationManager::class.java)?.notify(d.notificationId, notificationFor(context, d))
    }
}
