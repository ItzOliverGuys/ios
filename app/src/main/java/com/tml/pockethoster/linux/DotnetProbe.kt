package com.tml.pockethoster.linux

import com.tml.pockethoster.readiness.RuntimeCheckRecord
import java.io.File

/** One line of `dotnet --list-runtimes`, e.g. "Microsoft.NETCore.App 8.0.34 [/opt/dotnet/shared/...]". */
data class DotnetRuntimeLine(val framework: String, val version: String, val path: String)

data class DotnetProbeResult(
    val ok: Boolean,
    val runtimes: List<DotnetRuntimeLine>,
    /** The `Host:` architecture line of `dotnet --info`, e.g. "arm64". */
    val hostArchitecture: String?,
    val detail: String,
    val checkedAtMillis: Long,
)

/**
 * Runs the app's shared .NET runtime (filesDir/runtimes/dotnet/<version>, bound into the guest at
 * /opt/dotnet) inside a distribution under PRoot. The runtime is reused, never downloaded again,
 * and never replaced by another channel.
 *
 * CoreCLR's GC reserves a large virtual range at start; under PRoot on Android that reservation
 * fails (0x8007000E, dotnet/runtime #116431, #85556) unless `DOTNET_GCHeapHardLimit` is set, so
 * every run sets it, with `DOTNET_gcServer=0`.
 */
object DotnetProbe {
    const val HOST = "${ProotCommandBuilder.DOTNET_GUEST_DIR}/dotnet"

    /** The guest bind for an installed runtime folder. */
    fun bind(runtimeDir: File): Bind = Bind(runtimeDir.absolutePath, ProotCommandBuilder.DOTNET_GUEST_DIR)

    /**
     * 25 % of RAM rounded down to 256 MiB, clamped to 512..3072 MiB (or 512..1536 MiB on 32-bit
     * ARM so it fits the 2 GiB user address space), as the hex string .NET expects.
     */
    fun gcHeapHardLimit(totalRamBytes: Long?, is32Bit: Boolean = false): String {
        val mib = 1024L * 1024
        val maxMib = if (is32Bit) MemoryAllocation.AUTO_MAX_32BIT_MB.toLong() else 3072L
        val quarter = (totalRamBytes ?: (4L * 1024 * mib)) / 4
        val rounded = (quarter / (256 * mib)) * 256 * mib
        val clamped = rounded.coerceIn(512 * mib, maxMib * mib)
        return "0x" + java.lang.Long.toHexString(clamped)
    }

    fun env(totalRamBytes: Long?, is32Bit: Boolean = false): Map<String, String> = linkedMapOf(
        "DOTNET_ROOT" to ProotCommandBuilder.DOTNET_GUEST_DIR,
        "DOTNET_GCHeapHardLimit" to gcHeapHardLimit(totalRamBytes, is32Bit),
        "DOTNET_gcServer" to "0",
        "DOTNET_CLI_TELEMETRY_OPTOUT" to "1",
        "DOTNET_NOLOGO" to "1",
    )

    fun probe(
        runner: GuestRunner,
        totalRamBytes: Long?,
        is32Bit: Boolean = false,
        clock: () -> Long = System::currentTimeMillis,
    ): DotnetProbeResult {
        val env = env(totalRamBytes, is32Bit)
        val list = runner.run(listOf(HOST, "--list-runtimes"), env, timeoutMillis = 120_000)
        val runtimes = parseListRuntimes(list.stdout)
        if (!list.ok) {
            return DotnetProbeResult(false, runtimes, null, "${list.describe()}\n${(list.stdout + list.stderr).trim().takeLast(2000)}", clock())
        }
        val info = runner.run(listOf(HOST, "--info"), env, timeoutMillis = 120_000)
        val arch = parseHostArchitecture(info.stdout)
        val ok = info.ok && runtimes.any { it.framework == "Microsoft.NETCore.App" }
        val detail = if (info.ok) {
            "dotnet --list-runtimes: " + runtimes.joinToString { "${it.framework} ${it.version}" }.ifEmpty { "none" } +
                (arch?.let { "; host architecture $it" } ?: "")
        } else {
            "${info.describe()}\n${(info.stdout + info.stderr).trim().takeLast(2000)}"
        }
        return DotnetProbeResult(ok, runtimes, arch, detail, clock())
    }

    /** Where the managed check program (assets/runtime-check) is bound inside the guest. */
    const val CHECK_GUEST_DIR = "/opt/tml-pocket-hoster/runtime-check"
    const val CHECK_DLL = "RuntimeCheck.dll"

    /**
     * Runs `dotnet --list-runtimes`, then (when [checkDir] is bound) the managed check program,
     * which proves CoreCLR starts, the GC initialises with the heap limit, and ICU loads.
     */
    fun runtimeCheck(
        runner: GuestRunner,
        totalRamBytes: Long?,
        distroId: String,
        dotnetVersion: String,
        checkAvailable: Boolean,
        is32Bit: Boolean = false,
        clock: () -> Long = System::currentTimeMillis,
    ): RuntimeCheckRecord {
        val env = env(totalRamBytes, is32Bit)
        val list = runner.run(listOf(HOST, "--list-runtimes"), env, timeoutMillis = 120_000)
        val runtimes = parseListRuntimes(list.stdout)
        val names = runtimes.map { "${it.framework} ${it.version}" }
        if (!list.ok) {
            return RuntimeCheckRecord(distroId, dotnetVersion, false, names, null, null, null, null, env["DOTNET_GCHeapHardLimit"],
                "dotnet --list-runtimes: ${list.describe()} ${(list.stdout + list.stderr).trim().takeLast(1500)}", clock())
        }
        if (runtimes.none { it.framework == "Microsoft.NETCore.App" && it.version == dotnetVersion }) {
            return RuntimeCheckRecord(distroId, dotnetVersion, false, names, null, null, null, null, env["DOTNET_GCHeapHardLimit"],
                "Microsoft.NETCore.App $dotnetVersion is not listed by dotnet --list-runtimes (${names.joinToString().ifEmpty { "none" }})", clock())
        }
        if (!checkAvailable) {
            return RuntimeCheckRecord(distroId, dotnetVersion, false, names, null, null, null, null, env["DOTNET_GCHeapHardLimit"],
                "The runtime check program is not in this app build, so .NET could only be listed, not started", clock())
        }
        val r = runner.run(listOf(HOST, "$CHECK_GUEST_DIR/$CHECK_DLL"), env, timeoutMillis = 180_000)
        val kv = parseRuntimeCheck(r.stdout)
        val icu = parseBool(kv["icu"])
        val ok = r.ok && kv["result"] == "ok"
        val detail = if (ok) {
            "Ran ${kv["framework"]} (${kv["process_arch"]}) on ${kv["os"]}; ICU in use; GC limit ${env["DOTNET_GCHeapHardLimit"]}"
        } else {
            "${r.describe()}: " + (r.stdout + "\n" + r.stderr).trim().takeLast(1500)
        }
        return RuntimeCheckRecord(
            distroId = distroId,
            dotnetVersion = dotnetVersion,
            ok = ok,
            runtimes = names,
            hostArchitecture = kv["os_arch"],
            icu = icu,
            processArchitecture = kv["process_arch"],
            frameworkDescription = kv["framework"],
            gcHeapHardLimit = env["DOTNET_GCHeapHardLimit"],
            detail = detail,
            checkedAtMillis = clock(),
        )
    }

    /**
     * Program.cs prints C# booleans, which are "True"/"False"; toBooleanStrictOrNull alone only
     * accepts lowercase and turned both into null (so readiness never saw ICU as loaded).
     */
    fun parseBool(value: String?): Boolean? = value?.trim()?.lowercase()?.toBooleanStrictOrNull()

    /** `key=value` lines printed by native/runtime-check/Program.cs. */
    fun parseRuntimeCheck(output: String): Map<String, String> =
        output.lines().mapNotNull { line ->
            val i = line.indexOf('=')
            if (i <= 0) null else line.substring(0, i).trim() to line.substring(i + 1).trim()
        }.toMap()

    fun parseListRuntimes(output: String): List<DotnetRuntimeLine> =
        output.lines().mapNotNull { line ->
            val m = LINE.find(line.trim()) ?: return@mapNotNull null
            DotnetRuntimeLine(m.groupValues[1], m.groupValues[2], m.groupValues[3])
        }

    /** `dotnet --info` prints "Host:" then "  Version: …" and "  Architecture: arm64". */
    fun parseHostArchitecture(output: String): String? {
        val host = output.substringAfter("Host:", "")
        if (host.isEmpty()) return null
        return ARCH.find(host)?.groupValues?.get(1)
    }

    private val LINE = Regex("""^(\S+)\s+(\d+\.\d+\.\d+\S*)\s+\[(.+)]$""")
    private val ARCH = Regex("""Architecture:\s*(\S+)""")
}
