package com.tml.pockethoster.linux

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/**
 * hide_android.so (native/hide_android, built by CI for linux-aarch64 and linux-armhf glibc and
 * shipped in assets/linux/) copied out of the APK into app storage on first use, so it can be
 * bound into the guest and preloaded. The copy is replaced only when its bytes differ from the
 * asset, and is written to a temporary file that is renamed into place, so a run never sees a
 * half-written library. Pure Java I/O so it is unit-tested.
 */
object HideAndroidShim {
    const val ASSET_PATH = "linux/hide_android.so"
    const val ASSET_PATH_ARMHF = "linux/hide_android-armhf.so"

    fun assetPath(arch: GuestArch = GuestArch.ARM64): String = when (arch) {
        GuestArch.ARM64 -> ASSET_PATH
        GuestArch.ARM32 -> ASSET_PATH_ARMHF
    }

    /** ELF magic, expected class, little-endian, ET_DYN, and matching e_machine. */
    fun isSharedObjectFor(bytes: ByteArray, arch: GuestArch): Boolean {
        if (bytes.size < 20) return false
        val magic = bytes[0] == 0x7f.toByte() && bytes[1] == 'E'.code.toByte() && bytes[2] == 'L'.code.toByte() && bytes[3] == 'F'.code.toByte()
        val expectedClass = if (arch.is64Bit) 2 else 1
        val elfClass = bytes[4].toInt() == expectedClass
        val little = bytes[5].toInt() == 1
        val type = (bytes[16].toInt() and 0xff) or ((bytes[17].toInt() and 0xff) shl 8)
        val machine = (bytes[18].toInt() and 0xff) or ((bytes[19].toInt() and 0xff) shl 8)
        return magic && elfClass && little && type == 3 /* ET_DYN */ && machine == arch.elfMachine.code
    }

    /** ELF magic, 64-bit class, little-endian, and e_machine EM_AARCH64 (183). */
    fun isAarch64SharedObject(bytes: ByteArray): Boolean = isSharedObjectFor(bytes, GuestArch.ARM64)

    /**
     * Makes sure [targetDir]/hide_android.so holds the asset's bytes for [arch]. [openAsset]
     * returns null when the build has no shim (a local build that did not run the CI step); that
     * is reported as an error, because tModLoader cannot start without it.
     */
    fun ensure(targetDir: File, arch: GuestArch = GuestArch.ARM64, openAsset: () -> InputStream?): File {
        val asset = assetPath(arch)
        val bytes = openAsset()?.use { it.readBytes() }
            ?: throw IOException("This app build has no $asset (it is built by CI). tModLoader cannot start without it.")
        if (!isSharedObjectFor(bytes, arch)) throw IOException("$asset in this build is not a ${arch.archLabel} shared library")
        if (!targetDir.isDirectory && !targetDir.mkdirs()) throw IOException("Could not create ${targetDir.name}")
        val target = File(targetDir, TmlLinuxLaunch.SHIM_FILE)
        if (target.isFile && sha256(target.readBytes()) == sha256(bytes)) return target
        val temp = File(targetDir, ".${TmlLinuxLaunch.SHIM_FILE}.tmp")
        temp.writeBytes(bytes)
        temp.setReadable(true, false)
        temp.setExecutable(true, false)
        if (!temp.renameTo(target)) {
            temp.delete()
            throw IOException("Could not write ${target.name}")
        }
        return target
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
