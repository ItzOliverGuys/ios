package com.tml.pockethoster.service

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import com.tml.pockethoster.install.ComponentId
import com.tml.pockethoster.install.DependencyExecutor
import com.tml.pockethoster.install.InstallJob
import com.tml.pockethoster.install.InstallLayout
import com.tml.pockethoster.install.InstallationsOverview
import com.tml.pockethoster.install.InstalledComponent
import com.tml.pockethoster.install.VersionOrder
import com.tml.pockethoster.linux.AptDependencyInstaller
import com.tml.pockethoster.linux.Bind
import com.tml.pockethoster.linux.CancelSignal
import com.tml.pockethoster.linux.DependencyInstallException
import com.tml.pockethoster.linux.DependencyInstallResult
import com.tml.pockethoster.linux.DependencyProgress
import com.tml.pockethoster.linux.DependencySetId
import com.tml.pockethoster.linux.DependencySets
import com.tml.pockethoster.linux.DistroLocks
import com.tml.pockethoster.linux.DotnetProbe
import com.tml.pockethoster.linux.GuestArch
import com.tml.pockethoster.linux.GuestResult
import com.tml.pockethoster.linux.GuestRunner
import com.tml.pockethoster.linux.OutputStream
import com.tml.pockethoster.linux.ProotAvailability
import com.tml.pockethoster.linux.ProotEnvironment
import com.tml.pockethoster.linux.ProotRunner
import com.tml.pockethoster.readiness.ReadinessStore
import com.tml.pockethoster.readiness.RuntimeCheckRecord
import java.io.File

/**
 * Android wiring for running commands inside an installed distribution with the bundled PRoot:
 * PRoot and its loader come from nativeLibraryDir (extracted from the APK; the only executable
 * app folder on Android 10+), the root filesystem from filesDir/linux/distros/<id>, and PRoot's
 * temporary folder (also the guest's /tmp) from the app cache.
 */
object LinuxTools {
    private const val CHECK_ASSET_DIR = "runtime-check"

    fun abis(): List<String> = Build.SUPPORTED_ABIS.toList()

    /**
     * The ABI this app build runs as, e.g. armeabi-v7a for the 32-bit APK on a 64-bit phone.
     * Read from nativeLibraryDir; falls back to whether the process is 64-bit.
     */
    fun appAbi(context: Context): String? {
        val dir = context.applicationContext.applicationInfo.nativeLibraryDir
        dir?.let { ProotRunner.abiOfNativeLibraryDir(it) }?.let { return it }
        val list = if (android.os.Process.is64Bit()) Build.SUPPORTED_64_BIT_ABIS else Build.SUPPORTED_32_BIT_ABIS
        return list.firstOrNull()
    }

    /** Target Linux guest architecture for this device and app ABI, or null on non-ARM builds. */
    fun targetArch(context: Context): GuestArch? = GuestArch.forAndroid(abis(), appAbi(context))

    fun totalRam(context: Context): Long? = runCatching {
        val info = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(info)
        info.totalMem.takeIf { it > 0 }
    }.getOrNull()

    /** RAM the phone can hand out right now (Android's available figure), or null when unknown. */
    fun freeRam(context: Context): Long? = runCatching {
        val info = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(info)
        info.availMem.takeIf { it > 0 }
    }.getOrNull()

    fun rootfs(context: Context, distro: ComponentId): File =
        InstallLayout(context.applicationContext.filesDir).installDir(distro, "")

    fun environment(context: Context, distro: ComponentId, extraBinds: List<Bind> = emptyList()): ProotEnvironment {
        val app = context.applicationContext
        val lib = File(app.applicationInfo.nativeLibraryDir)
        return ProotEnvironment(
            prootBinary = File(lib, ProotRunner.PROOT_LIB),
            loaderBinary = File(lib, ProotRunner.LOADER_LIB),
            rootfs = rootfs(app, distro),
            tmpDir = File(app.cacheDir, "proot/${distro.id}"),
            extraBinds = extraBinds,
            bindDevFd = !File("/dev/fd").exists(),
        )
    }

    /** A runner whose availability also accounts for this build's ABI. */
    fun runner(context: Context, env: ProotEnvironment): ProotRunner = ProotRunner(env, abis(), appAbi = appAbi(context))

    fun availability(context: Context, distro: ComponentId): ProotAvailability =
        ProotRunner.availability(environment(context, distro), abis(), appAbi = appAbi(context))

    /** Whether apt can run in some distribution on this device and build (ignores the rootfs). */
    fun packageInstallAvailability(context: Context): ProotAvailability {
        return ProotRunner.availability(environment(context, ComponentId.DEBIAN_13), abis(), checkRootfs = false, appAbi = appAbi(context))
    }

    /** The newest installed .NET 8.0 runtime matching [targetArch] (when known), the only channel the app uses. */
    fun dotnet8(installed: List<InstalledComponent>, targetArch: GuestArch? = null): InstalledComponent? {
        val candidates = installed.filter {
            it.component == ComponentId.DOTNET_RUNTIME && InstallationsOverview.channelOf(it) == "8.0"
        }
        val archMatched = if (targetArch != null) candidates.filter { it.architecture == targetArch.dpkgArch } else candidates
        return (archMatched.ifEmpty { if (targetArch == null) candidates else emptyList() })
            .maxWithOrNull { a, b -> VersionOrder.compare(a.version, b.version) }
    }

    /** Copies the managed runtime check program from the APK assets, if this build has it. */
    fun runtimeCheckDir(context: Context): File? {
        val app = context.applicationContext
        val names = runCatching { app.assets.list(CHECK_ASSET_DIR)?.toList() }.getOrNull().orEmpty()
        if (DotnetProbe.CHECK_DLL !in names) return null
        val dir = File(app.filesDir, "linux/tools/runtime-check")
        dir.mkdirs()
        names.forEach { name ->
            val target = File(dir, name)
            app.assets.open("$CHECK_ASSET_DIR/$name").use { input ->
                val bytes = input.readBytes()
                if (!target.isFile || !target.readBytes().contentEquals(bytes)) target.writeBytes(bytes)
            }
        }
        return dir
    }

    /**
     * Runs .NET 8 inside [distro] (dotnet --list-runtimes, then the managed check program) and
     * saves the result. Holds the distribution's lock so it never overlaps an apt run.
     */
    fun checkRuntime(context: Context, distro: ComponentId, installed: List<InstalledComponent>): RuntimeCheckRecord? {
        val app = context.applicationContext
        val arch = targetArch(app)
        val dotnet = dotnet8(installed, arch) ?: return null
        val dotnetDir = File(app.filesDir, dotnet.relativePath)
        val checkDir = runtimeCheckDir(app)
        val binds = listOfNotNull(DotnetProbe.bind(dotnetDir), checkDir?.let { Bind(it.absolutePath, DotnetProbe.CHECK_GUEST_DIR) })
        val runner = runner(app, environment(app, distro, binds))
        if (runner.availability() is ProotAvailability.Unavailable) return null
        val is32Bit = arch?.is64Bit == false
        val record = DistroLocks.withLock(distro.id) {
            DotnetProbe.runtimeCheck(runner, totalRam(app), distro.id, dotnet.version, checkDir != null, is32Bit = is32Bit)
        }
        ReadinessStore(app.filesDir).saveRuntimeCheck(record)
        return record
    }
}

/**
 * The app's [DependencyExecutor]: apt inside the job's distribution through PRoot. After the
 * .NET 8 dependencies are installed it also runs the .NET check, so readiness is fresh.
 */
class ProotDependencyExecutor(private val context: Context) : DependencyExecutor {
    override fun execute(
        job: InstallJob,
        cancel: CancelSignal,
        abort: CancelSignal,
        onProgress: (DependencyProgress) -> Unit,
        log: (String) -> Unit,
    ): DependencyInstallResult {
        val app = context.applicationContext
        val setId = DependencySetId.fromId(job.dependencySet) ?: throw DependencyInstallException("Unknown dependency set ${job.dependencySet}")
        val set = DependencySets.get(job.component, setId) ?: throw DependencyInstallException("${setId.title} are not defined for ${job.component.displayName}")
        val runner = LinuxTools.runner(app, LinuxTools.environment(app, job.component))
        (runner.availability() as? ProotAvailability.Unavailable)?.let { throw DependencyInstallException(it.reason) }
        val logging = object : GuestRunner by runner {
            override fun run(
                command: List<String>,
                guestEnv: Map<String, String>,
                timeoutMillis: Long,
                cancel: CancelSignal,
                onLine: (OutputStream, String) -> Unit,
            ): GuestResult {
                log("$ " + command.joinToString(" "))
                return runner.run(command, guestEnv, timeoutMillis, cancel, onLine)
            }
        }
        val targetArch = LinuxTools.targetArch(app) ?: GuestArch.ARM64
        val installer = AptDependencyInstaller(
            LinuxTools.rootfs(app, job.component),
            job.component.id,
            logging,
            targetArch = targetArch,
            log = log,
        )
        val result = installer.install(set, cancel, onProgress, abort)
        if (setId == DependencySetId.DOTNET8) {
            val installed = InstallationsController.manager(app).installed()
            runCatching { LinuxTools.checkRuntime(app, job.component, installed) }
                .onSuccess { r -> r?.let { log("== .NET check: ${if (it.ok) "OK" else "FAILED"} — ${it.detail}") } }
                .onFailure { log("== .NET check could not run: ${it.message}") }
        }
        return result
    }
}
