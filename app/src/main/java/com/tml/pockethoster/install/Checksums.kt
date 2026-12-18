package com.tml.pockethoster.install

import java.io.File
import java.io.IOException
import java.security.MessageDigest

class ChecksumMismatchException(message: String) : IOException(message)

object Checksums {
    fun compute(file: File, algorithm: ChecksumAlgorithm, control: JobControl = JobControl { null }, onProgress: (Double) -> Unit = {}): String {
        val digest = MessageDigest.getInstance(algorithm.javaName)
        val total = file.length().coerceAtLeast(1)
        var done = 0L
        file.inputStream().buffered(256 * 1024).use { input ->
            val buffer = ByteArray(256 * 1024)
            var sinceCheck = 0L
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
                done += read
                sinceCheck += read
                if (sinceCheck >= 4L * 1024 * 1024) {
                    sinceCheck = 0
                    control.throwIfStopped()
                    onProgress(done.toDouble() / total)
                }
            }
        }
        onProgress(1.0)
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** Throws [ChecksumMismatchException] unless [file] hashes to [expected]. */
    fun verify(file: File, expected: Checksum, control: JobControl = JobControl { null }, onProgress: (Double) -> Unit = {}) {
        val actual = compute(file, expected.algorithm, control, onProgress)
        if (!actual.equals(expected.hex, ignoreCase = true)) {
            throw ChecksumMismatchException(
                "${expected.algorithm.label} mismatch: expected ${expected.hex.take(12)}…, got ${actual.take(12)}…",
            )
        }
    }
}
