package com.tml.pockethoster.linux

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/**
 * hide_android.so (native/hide_android, built by CI for linux-aarch64 glibc and shipped as
 * assets/linux/hide_android.so) copied out of the APK into app storage on first use, so it can
 * be bound into the guest and preloaded. The copy is replaced only when its bytes differ from
 * the asset, and is written to a temporary file that is renamed into place, so a run never sees
 * a half-written library. Pure Java I/O so it is unit-tested.
 */
object HideAndroidShim {
    const val ASSET_PATH = "linux/hide_android.so"

    /** ELF magic, 64-bit class, little-endian, and e_machine EM_AARCH64 (183). */
    fun isAarch64SharedObject(bytes: ByteArray): Boolean {
        if (bytes.size < 20) return false
        val magic = bytes[0] == 0x7f.toByte() && bytes[1] == 'E'.code.toByte() && bytes[2] == 'L'.code.toByte() && bytes[3] == 'F'.code.toByte()
        val elf64 = bytes[4].toInt() == 2
        val little = bytes[5].toInt() == 1
        val type = (bytes[16].toInt() and 0xff) or ((bytes[17].toInt() and 0xff) shl 8)
        val machine = (bytes[18].toInt() and 0xff) or ((bytes[19].toInt() and 0xff) shl 8)
        return magic && elf64 && little && type == 3 /* ET_DYN */ && machine == 183
    }

    /**
     * Makes sure [targetDir]/hide_android.so holds the asset's bytes. [openAsset] returns null
     * when the build has no shim (a local build that did not run the CI step); that is reported
     * as an error, because tModLoader cannot start without it.
     */
    fun ensure(targetDir: File, openAsset: () -> InputStream?): File {
        val bytes = openAsset()?.use { it.readBytes() }
            ?: throw IOException("This app build has no $ASSET_PATH (it is built by CI). tModLoader cannot start without it.")
        if (!isAarch64SharedObject(bytes)) throw IOException("$ASSET_PATH in this build is not an AArch64 shared library")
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
