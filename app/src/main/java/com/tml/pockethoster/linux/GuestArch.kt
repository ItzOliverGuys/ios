package com.tml.pockethoster.linux

/**
 * Target Linux/Android CPU architecture supported by PRoot and the Linux environment.
 *
 * - [ARM64]: 64-bit ARM (`arm64-v8a` Android ABI -> `arm64` Debian/Ubuntu, `linux-arm64` .NET, `linux_arm64` frp).
 * - [ARM32]: 32-bit ARM hard-float (`armeabi-v7a` Android ABI -> `armhf` Debian/Ubuntu, `linux-arm` .NET, `linux_arm_hf` frp).
 */
enum class GuestArch(
    val androidAbi: String,
    val dpkgArch: String,
    val debianBranch: String,
    val ubuntuArch: String,
    val dotnetRid: String,
    val frpAssetArch: String,
    val multiarchDir: String,
    val elfMachine: ElfMachine,
    val is64Bit: Boolean,
    val archLabel: String,
    val compatArch: String,
) {
    ARM64(
        androidAbi = "arm64-v8a",
        dpkgArch = "arm64",
        debianBranch = "dist-arm64v8",
        ubuntuArch = "arm64",
        dotnetRid = "linux-arm64",
        frpAssetArch = "linux_arm64",
        multiarchDir = "aarch64-linux-gnu",
        elfMachine = ElfMachine.AARCH64,
        is64Bit = true,
        archLabel = "AArch64",
        compatArch = "arm64",
    ),
    ARM32(
        androidAbi = "armeabi-v7a",
        dpkgArch = "armhf",
        debianBranch = "dist-arm32v7",
        ubuntuArch = "armhf",
        dotnetRid = "linux-arm",
        frpAssetArch = "linux_arm_hf",
        multiarchDir = "arm-linux-gnueabihf",
        elfMachine = ElfMachine.ARM,
        is64Bit = false,
        archLabel = "ARM (armhf)",
        compatArch = "arm32",
    ),
    ;

    val dotnetRuntimeFile: String get() = "dotnet-runtime-$dotnetRid.tar.gz"

    val libraryDirs: List<String>
        get() = listOf(
            "/lib/$multiarchDir",
            "/usr/lib/$multiarchDir",
            "/lib",
            "/usr/lib",
            "/usr/local/lib",
            "/lib64",
        )

    fun ldconfigMatches(line: String): Boolean = when (this) {
        ARM64 -> line.contains("AArch64") || line.contains("aarch64")
        ARM32 -> line.contains("hard-float") || line.contains("arm-linux-gnueabihf") || line.contains(",ARM)")
    }

    companion object {
        val SUPPORTED_ANDROID_ABIS: List<String> = entries.map { it.androidAbi }

        /** Resolves the guest architecture for the given Android device ABIs and app process ABI. */
        fun forAndroid(supportedAbis: List<String>, appAbi: String? = null): GuestArch? {
            if (appAbi != null) {
                val match = entries.firstOrNull { it.androidAbi == appAbi } ?: return null
                return match.takeIf { it.androidAbi in supportedAbis }
            }
            return entries.firstOrNull { it.androidAbi in supportedAbis }
        }

        fun forDpkgArch(arch: String?): GuestArch? =
            entries.firstOrNull { it.dpkgArch == arch }
    }
}
