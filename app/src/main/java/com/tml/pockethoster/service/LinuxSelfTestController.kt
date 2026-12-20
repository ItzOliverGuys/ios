package com.tml.pockethoster.service

import android.content.Context
import android.os.Build
import com.tml.pockethoster.BuildConfig
import com.tml.pockethoster.install.Bytes
import com.tml.pockethoster.install.ComponentId
import com.tml.pockethoster.linux.Bind
import com.tml.pockethoster.linux.CancelSignal
import com.tml.pockethoster.linux.DistroLocks
import com.tml.pockethoster.linux.DotnetProbe
import com.tml.pockethoster.linux.LinuxSelfTest
import com.tml.pockethoster.linux.SelfTestCheck
import com.tml.pockethoster.linux.SelfTestDotnet
import com.tml.pockethoster.linux.SelfTestInput
import com.tml.pockethoster.linux.SelfTestReport
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** What the self-test sheet shows for one distribution. */
sealed class SelfTestState {
    data object Idle : SelfTestState()

    data class Running(
        val startedAtMillis: Long,
        val current: String?,
        val checks: List<SelfTestCheck>,
        val includeNetwork: Boolean,
    ) : SelfTestState()

    data class Done(val report: SelfTestReport, val logFile: File?) : SelfTestState()

    /** The test could not start (another job holds the distribution, or it is not installed). */
    data class Refused(val reason: String) : SelfTestState()
}

/**
 * Runs [LinuxSelfTest] for an installed distribution on a background thread, one at a time per
 * distribution, holding the distribution's lock so it never overlaps an apt run. The finished log
 * is saved to filesDir/linux/selftest/<distro>.log so it survives the sheet being closed.
 */
object LinuxSelfTestController {
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "linux-selftest").apply { isDaemon = true } }
    private val _states = MutableStateFlow<Map<ComponentId, SelfTestState>>(emptyMap())
    private val cancels = HashMap<ComponentId, AtomicBoolean>()

    val states: StateFlow<Map<ComponentId, SelfTestState>> = _states.asStateFlow()

    private fun set(distro: ComponentId, state: SelfTestState) = _states.update { it + (distro to state) }

    fun reset(distro: ComponentId) {
        if (_states.value[distro] !is SelfTestState.Running) set(distro, SelfTestState.Idle)
    }

    fun cancel(distro: ComponentId) {
        synchronized(cancels) { cancels[distro]?.set(true) }
    }

    fun start(context: Context, distro: ComponentId, includeNetwork: Boolean) {
        val app = context.applicationContext
        if (_states.value[distro] is SelfTestState.Running) return
        val flag = AtomicBoolean(false)
        synchronized(cancels) { cancels[distro] = flag }
        set(distro, SelfTestState.Running(System.currentTimeMillis(), null, emptyList(), includeNetwork))
        io.execute {
            val state = runCatching { run(app, distro, includeNetwork, flag) }
                .getOrElse { SelfTestState.Refused("The self-test stopped with an error: ${it.message ?: it.javaClass.simpleName}") }
            set(distro, state)
        }
    }

    private fun run(app: Context, distro: ComponentId, includeNetwork: Boolean, cancelFlag: AtomicBoolean): SelfTestState {
        val manager = InstallationsController.manager(app)
        val installed = manager.installed()
        val distroInstall = installed.firstOrNull { it.component == distro }
            ?: return SelfTestState.Refused("${distro.displayName} is not installed")
        manager.jobs().firstOrNull { it.component == distro && it.phase.active }?.let {
            return SelfTestState.Refused("An install is running in ${distro.displayName} (${it.phaseLabel}); run the self-test after it finishes")
        }
        val lock = DistroLocks.lockFor(distro.id)
        if (!lock.tryLock()) return SelfTestState.Refused("apt is running in ${distro.displayName}; run the self-test after it finishes")
        try {
            val targetArch = LinuxTools.targetArch(app) ?: com.tml.pockethoster.linux.GuestArch.ARM64
            val dotnet = LinuxTools.dotnet8(installed, targetArch)
            val checkDir = runCatching { LinuxTools.runtimeCheckDir(app) }.getOrNull()
            val binds = listOfNotNull(
                dotnet?.let { DotnetProbe.bind(File(app.filesDir, it.relativePath)) },
                checkDir?.let { Bind(it.absolutePath, DotnetProbe.CHECK_GUEST_DIR) },
            )
            val env = LinuxTools.environment(app, distro, binds)
            val runner = LinuxTools.runner(app, env)
            val ram = LinuxTools.totalRam(app)
            val input = SelfTestInput(
                distro = distro,
                distroVersion = distroInstall.version,
                environment = env,
                availability = runner.availability(),
                includeNetwork = includeNetwork,
                dotnet = dotnet?.let { SelfTestDotnet(it.version, checkDir != null) },
                totalRamBytes = ram,
                header = header(app, ram),
                targetArch = targetArch,
            )
            val report = LinuxSelfTest(input, runner).run(
                cancel = CancelSignal { cancelFlag.get() },
                onRunning = { title ->
                    _states.update { m ->
                        val s = m[distro] as? SelfTestState.Running ?: return@update m
                        m + (distro to s.copy(current = title))
                    }
                },
                onCheck = { check ->
                    _states.update { m ->
                        val s = m[distro] as? SelfTestState.Running ?: return@update m
                        m + (distro to s.copy(checks = s.checks + check))
                    }
                },
            )
            val log = runCatching {
                File(app.filesDir, "linux/selftest").apply { mkdirs() }.let { dir ->
                    File(dir, "${distro.id}.log").apply { writeText(report.toLog()) }
                }
            }.getOrNull()
            // dpkg may have changed (nothing here installs, but apt-get update refreshes indexes).
            InstallationsController.refresh(app)
            return SelfTestState.Done(report, log)
        } finally {
            lock.unlock()
        }
    }

    /** Device and build facts at the top of the log; read from Android, nothing guessed. */
    private fun header(app: Context, ram: Long?): List<Pair<String, String>> = listOf(
        "App" to "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}), build ABI setting ${BuildConfig.TARGET_ABI}",
        "Device" to "${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})",
        "Android" to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
        "Kernel" to (System.getProperty("os.version") ?: "unknown"),
        "Device ABIs" to Build.SUPPORTED_ABIS.joinToString(),
        "App runs as" to (LinuxTools.appAbi(app) ?: "unknown"),
        "nativeLibraryDir" to (app.applicationInfo.nativeLibraryDir ?: "unknown"),
        "RAM" to (ram?.let { Bytes.format(it) } ?: "unknown"),
    )
}
