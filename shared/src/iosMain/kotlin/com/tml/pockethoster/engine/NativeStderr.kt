@file:OptIn(ExperimentalForeignApi::class)

package com.tml.pockethoster.engine

import kotlin.concurrent.AtomicInt
import kotlin.concurrent.AtomicReference
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import platform.posix.close
import platform.posix.dup
import platform.posix.dup2
import platform.posix.write

/**
 * Copies everything native code writes to stderr (file descriptor 2) into the server console: the
 * Mono runtime's own log ("[mono ...]"), the app's runtime setup ("[tph-mono] ..."), assertion
 * messages and anything a native library prints. An iOS app has no terminal, so without this those
 * lines are lost. Installed once per process, before the runtime starts; every byte is still written
 * to the original stderr too (Xcode's console, `simctl launch --console-pty` in CI).
 *
 * Managed Console.Out / Console.Error do not come through here: the bootstrap points them at the
 * server's own console pipe.
 */
object NativeStderr {
    private val installed = AtomicInt(0)
    private val sink = AtomicReference<((String) -> Unit)?>(null)

    /** Where captured lines go from now on (the engine that runs the current server). */
    fun setSink(onLine: ((String) -> Unit)?) {
        sink.value = onLine
    }

    /** Redirects fd 2 into a pipe the app reads. Returns null on success, else why it could not. */
    fun install(): String? {
        if (!installed.compareAndSet(0, 1)) return null
        val pipe = Pipe.open() ?: return "pipe() failed"
        val original = dup(2)
        if (original < 0) return "dup(2) failed"
        if (dup2(pipe.writeFd, 2) < 0) {
            close(original)
            return "dup2 failed"
        }
        pipe.closeWrite() // fd 2 keeps the pipe's write end open
        MonoHost.startThread("native-stderr") {
            val buffer = ByteArray(8 * 1024)
            val splitter = LineSplitter { line -> if (line.isNotBlank()) sink.value?.invoke(line) }
            while (true) {
                val chunk = pipe.readChunk(buffer) ?: break
                chunk.usePinned { pinned -> write(original, pinned.addressOf(0), chunk.size.convert()) }
                splitter.feed(chunk)
            }
            splitter.finish()
        }
        return null
    }
}
