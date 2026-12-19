package com.tml.pockethoster.runtime

import android.content.Context
import android.system.Os
import android.system.OsConstants
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

/**
 * Prepares and loads Android CoreCLR's JNI crypto provider (`libSystem.Security.Cryptography.Native.Android.so`)
 * with read+execute-only (`0500`) permissions required on Android 14+ (API 34+), and patches the
 * `.NET 10.0.16` ARM64 crypto library using the API 28+ shim so TLS/HTTPS/WebSocket handshakes
 * inside `SslStream` work cleanly with `net.dot.android.crypto.*`.
 */
object AndroidCryptoSupport {
    private const val TAG = "PocketHosterCrypto"
    private const val CRYPTO_LIB_NAME = "libSystem.Security.Cryptography.Native.Android.so"
    private val READ_EXEC_MODE = OsConstants.S_IRUSR or OsConstants.S_IXUSR // 0500

    @Volatile
    private var loaded: Boolean = false

    fun hardenNativePermissions(coreClrDir: File) {
        coreClrDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".so") }
            ?.forEach { soFile ->
                runCatching { Os.chmod(soFile.absolutePath, READ_EXEC_MODE) }
            }
    }

    fun prepareAndLoadCryptoProvider(
        context: Context,
        coreClrDir: File,
        abi: String,
        installedVersion: String?,
        source: CoreClrSource,
    ) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return

            // For downloaded .NET 10 ARM64 runtimes, swap in the patched API 28+ crypto shim
            if (source == CoreClrSource.DOWNLOADED &&
                abi == RuntimeEnvironment.ABI_ARM64 &&
                installedVersion?.startsWith("10.") == true
            ) {
                installPatchedCryptoShimIfBundled(context, coreClrDir, abi)
            }

            // Ensure all .so files in filesDir are non-writable (0500) for Android 14+ DCL rules
            if (source == CoreClrSource.DOWNLOADED) {
                hardenNativePermissions(coreClrDir)
            }

            val cryptoFile = File(coreClrDir, CRYPTO_LIB_NAME)
            if (!cryptoFile.isFile) {
                Log.w(TAG, "Crypto library not present at ${cryptoFile.absolutePath}")
                return
            }

            if (source == CoreClrSource.DOWNLOADED) {
                runCatching { Os.chmod(cryptoFile.absolutePath, READ_EXEC_MODE) }
            }
            System.load(cryptoFile.absolutePath)
            loaded = true
            Log.i(TAG, "Loaded Android crypto provider from ${cryptoFile.absolutePath}")
        }
    }

    private fun installPatchedCryptoShimIfBundled(context: Context, coreClrDir: File, abi: String) {
        val assetPath = "runtime/$abi/$CRYPTO_LIB_NAME"
        val bundledBytes = runCatching {
            context.assets.open(assetPath).use { it.readBytes() }
        }.getOrNull() ?: return

        val target = File(coreClrDir, CRYPTO_LIB_NAME)
        val expectedDigest = sha256(bundledBytes)
        if (target.isFile && runCatching { sha256(target.readBytes()) }.getOrNull() == expectedDigest) {
            return
        }

        val tmp = File(coreClrDir, ".crypto-shim.tmp")
        try {
            if (tmp.exists()) tmp.delete()
            FileOutputStream(tmp).use { out ->
                Os.fchmod(out.fd, READ_EXEC_MODE)
                out.write(bundledBytes)
                out.fd.sync()
            }
            if (target.exists()) {
                runCatching { target.setWritable(true, true) }
                target.delete()
            }
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            runCatching { Os.chmod(target.absolutePath, READ_EXEC_MODE) }
            Log.i(TAG, "Installed patched .NET 10 Android crypto shim into ${target.absolutePath}")
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }
}
