package com.tml.pockethoster.linux

import com.tml.pockethoster.install.ComponentId

/** A named group of distribution packages the app can install inside a Linux environment. */
enum class DependencySetId(val id: String, val title: String) {
    /** Libraries .NET 8 needs (ICU, OpenSSL, zlib, C/C++ runtime, CA certificates, time zones). */
    DOTNET8("dotnet8-deps", ".NET 8 dependencies"),

    /** The Mono runtime and class libraries that vanilla Terraria's TerrariaServer.exe needs. */
    MONO("mono-runtime", "Mono runtime for Terraria"),
    ;

    companion object {
        fun fromId(id: String?): DependencySetId? = entries.firstOrNull { it.id == id }
    }
}

/** A package the set needs, with what proves it works once installed. */
data class PackageSpec(
    val name: String,
    /** Why it is needed, for the details sheet. */
    val purpose: String,
    /** A file it must provide, guest path, checked on the host side after install. */
    val providesFile: String? = null,
) {
    /** Resolved guest path for [arch], replacing `aarch64-linux-gnu` with `arch.multiarchDir`. */
    fun providesFileFor(arch: GuestArch): String? =
        providesFile?.replace("aarch64-linux-gnu", arch.multiarchDir)
}

/** One dependency set for one distribution: exact package names and where they were checked. */
data class DependencySet(
    val id: DependencySetId,
    val distro: ComponentId,
    val packages: List<PackageSpec>,
    val sources: List<String>,
    val note: String,
) {
    val packageNames: List<String> get() = packages.map { it.name }
    val key: String get() = key(distro, id)

    companion object {
        fun key(distro: ComponentId, id: DependencySetId): String = "${distro.id}@${id.id}"
    }
}

/**
 * Researched package names (2026-12-19). Debian 13 "trixie" and Ubuntu 24.04 "noble" both
 * finished the 64-bit time_t transition, so OpenSSL 3 is `libssl3t64` in both (the old name
 * `libssl3` is only a virtual package there). Every package below exists for arm64 (or `all`):
 *
 *  - .NET 8 dependency list: dotnet/core release-notes/8.0/linux-packages.md (Ubuntu 24.04:
 *    libc6 libgcc-s1 libicu74 libssl3 libstdc++6 zlib1g; Debian 12: the same plus tzdata with
 *    libicu72). Debian 13 is not listed there (it is on the 8.0 supported-os list); its ICU is
 *    libicu76. ca-certificates is needed for https (same document).
 *  - packages.debian.org/trixie: libicu76 76.1-4, libssl3t64 3.5.x, ca-certificates 20250419,
 *    tzdata, zlib1g, libgcc-s1 / libstdc++6 14.2.0-19, mono-runtime 6.12.0.199+dfsg-6 (arm64).
 *  - packages.ubuntu.com/noble: libicu74 74.2-1ubuntu3, libssl3t64 3.0.13, ca-certificates,
 *    tzdata, zlib1g, libgcc-s1 / libstdc++6, mono-runtime 6.8.0.105+dfsg-3.6ubuntu2 (universe).
 *
 * Only packages missing from the distribution's dpkg database are installed.
 */
object DependencySets {
    private val DOTNET_DOC = "https://github.com/dotnet/core/blob/main/release-notes/8.0/linux-packages.md"
    private val DOTNET_OS = "https://github.com/dotnet/core/blob/main/release-notes/8.0/supported-os.md"

    private fun dotnetPackages(icu: String, icuMajor: Int) = listOf(
        PackageSpec("ca-certificates", "TLS certificates for https", "/etc/ssl/certs/ca-certificates.crt"),
        PackageSpec("libc6", "GNU C library"),
        PackageSpec("libgcc-s1", "GCC runtime (libgcc_s.so.1)"),
        PackageSpec(icu, "ICU $icuMajor, loaded by .NET for globalization", "/usr/lib/aarch64-linux-gnu/libicuuc.so.$icuMajor"),
        PackageSpec("libssl3t64", "OpenSSL 3, loaded by .NET for TLS and cryptography", "/usr/lib/aarch64-linux-gnu/libssl.so.3"),
        PackageSpec("libstdc++6", "C++ runtime"),
        PackageSpec("tzdata", "Time zone data"),
        PackageSpec("zlib1g", "zlib compression", "/usr/lib/aarch64-linux-gnu/libz.so.1"),
    )

    /**
     * What TerrariaServer.exe references (mscorlib, System, System.Core, System.Xml,
     * System.Runtime.Serialization, System.Data via Newtonsoft.Json, System.Xml.Linq,
     * System.Drawing, System.Windows.Forms, WindowsBase); mono-runtime brings the core ones.
     * System.Windows.Forms pulls in libgdiplus.
     */
    private fun monoPackages(version: String) = listOf(
        PackageSpec("mono-runtime", "Mono $version runtime", "/usr/bin/mono"),
        PackageSpec("libmono-system-runtime-serialization4.0-cil", "System.Runtime.Serialization (Newtonsoft.Json, favorites.json)"),
        PackageSpec("libmono-system-data4.0-cil", "System.Data (Newtonsoft.Json)"),
        PackageSpec("libmono-system-xml-linq4.0-cil", "System.Xml.Linq"),
        PackageSpec("libmono-system-drawing4.0-cil", "System.Drawing (referenced by TerrariaServer.exe)"),
        PackageSpec("libmono-system-windows-forms4.0-cil", "System.Windows.Forms (referenced by TerrariaServer.exe)"),
        PackageSpec("libmono-windowsbase4.0-cil", "WindowsBase (world loading)"),
    )

    val ALL: List<DependencySet> = listOf(
        DependencySet(
            DependencySetId.DOTNET8, ComponentId.DEBIAN_13, dotnetPackages("libicu76", 76),
            listOf(DOTNET_DOC, DOTNET_OS, "https://packages.debian.org/trixie/libicu76", "https://packages.debian.org/trixie/libssl3t64"),
            "Debian 13 is not in Microsoft's .NET 8 package list; the Debian 12 list is used with trixie's names (libicu76, libssl3t64).",
        ),
        DependencySet(
            DependencySetId.DOTNET8, ComponentId.UBUNTU_24_04, dotnetPackages("libicu74", 74),
            listOf(DOTNET_DOC, DOTNET_OS, "https://packages.ubuntu.com/noble/libicu74", "https://packages.ubuntu.com/noble/libssl3t64"),
            "Microsoft's Ubuntu 24.04 list, with tzdata and ca-certificates added.",
        ),
        DependencySet(
            DependencySetId.MONO, ComponentId.DEBIAN_13, monoPackages("6.12"),
            listOf("https://packages.debian.org/trixie/mono-runtime", "https://packages.debian.org/trixie/libmono-system-windows-forms4.0-cil"),
            "Mono 6.12.0.199 (arm64) from Debian 13. TerrariaServer.exe 1.4.2.3 and 1.4.6.2 ran with exactly these packages " +
                "(apt --no-install-recommends) on Debian 13 arm64; fewer was not enough (World loading needs WindowsBase, " +
                "favorites and localization need System.Runtime.Serialization and System.Data).",
        ),
        DependencySet(
            DependencySetId.MONO, ComponentId.UBUNTU_24_04, monoPackages("6.8"),
            listOf("https://packages.ubuntu.com/noble/mono-runtime"),
            "Mono 6.8.0.105 (arm64) from Ubuntu 24.04's universe component, same package names as Debian. Not run with Terraria " +
                "on Ubuntu yet; new servers use Debian 13.",
        ),
    )

    fun get(distro: ComponentId, id: DependencySetId): DependencySet? = ALL.firstOrNull { it.distro == distro && it.id == id }

    fun forDistro(distro: ComponentId): List<DependencySet> = ALL.filter { it.distro == distro }

    /** The ICU major version a distribution provides, used by the ICU check. */
    fun icuMajor(distro: ComponentId): Int? = when (distro) {
        ComponentId.DEBIAN_13 -> 76
        ComponentId.UBUNTU_24_04 -> 74
        else -> null
    }

    /** Packages of [set] the dpkg database does not list as installed. */
    fun missing(set: DependencySet, db: DpkgDatabase): List<String> = set.packageNames.filter { !db.isInstalled(it) }
}
