@file:OptIn(ExperimentalForeignApi::class)

package com.tml.pockethoster.engine

import com.tml.pockethoster.mono.native.tph_is_simulator
import com.tml.pockethoster.mono.native.tph_last_error
import com.tml.pockethoster.mono.native.tph_mono_aot_image
import com.tml.pockethoster.mono.native.tph_mono_exec
import com.tml.pockethoster.mono.native.tph_mono_init
import com.tml.pockethoster.mono.native.tph_mono_is_started
import com.tml.pockethoster.mono.native.tph_mono_set_crash_log
import com.tml.pockethoster.mono.native.tph_mono_set_probe_dir
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.allocArrayOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.cstr
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import platform.Foundation.NSThread
import platform.darwin.DISPATCH_TIME_FOREVER
import platform.darwin.dispatch_semaphore_create
import platform.darwin.dispatch_semaphore_signal
import platform.darwin.dispatch_semaphore_wait
import platform.posix.close
import platform.posix.pipe
import platform.posix.read
import platform.posix.setenv
import platform.posix.write

/**
 * The embedded Mono runtime: started once per process in interpreter mode (it cannot be shut down
 * and started again), then used to run managed entry points on a dedicated thread with a large
 * stack, once per server start. iOS allows no second process, so everything runs here, in the app.
 */
object MonoHost {
    /** Managed code needs a deep stack; Terraria's world generation recurses a lot. */
    private const val THREAD_STACK_BYTES = 16_777_216uL

    val isSimulator: Boolean get() = tph_is_simulator() == 1

    fun lastError(): String = tph_last_error()?.toKString().orEmpty()

    /** True once the runtime runs in this process (from the first server start until the app ends). */
    val isStarted: Boolean get() = tph_mono_is_started() == 1

    /** The AOT-compiled CoreLib image the runtime uses; empty before start or without one. */
    val aotImage: String get() = tph_mono_aot_image()?.toKString().orEmpty()

    /** The GC heap limit the runtime started with (MB), 0 when none was set. */
    var startedHeapMb: Int = 0
        private set

    /** File a fatal unhandled managed exception is appended to before the app closes ("" for none). */
    fun setCrashLog(path: String) {
        tph_mono_set_crash_log(path)
    }

    /** Starts the runtime if it isn't yet; null on success, else why it failed. Call off the main thread. */
    fun ensureStarted(paths: DarwinPaths, maxHeapMb: Int? = null): String? {
        // The GC heap limit is read once, when the runtime starts: the first server of the app session sets it.
        if (!isStarted && maxHeapMb != null && maxHeapMb > 0) {
            setenv("MONO_GC_PARAMS", "max-heap-size=${maxHeapMb}m", 1)
            startedHeapMb = maxHeapMb
        }
        val native = "${paths.frameworksDir}:${paths.bundleDir}"
        val rc = tph_mono_init(paths.dotnetDir, native, paths.bundleDir, paths.frameworksDir)
        return if (rc == 0) null else lastError().ifEmpty { "The Mono runtime did not start" }
    }

    /** Runs [assemblyPath]'s Main with [args] on the calling thread; returns its exit code (-1 = not run). */
    fun exec(assemblyPath: String, args: List<String>, probeDir: String = ""): Int = memScoped {
        tph_mono_set_probe_dir(probeDir)
        val argv = allocArrayOf(args.map { it.cstr.getPointer(this) })
        tph_mono_exec(assemblyPath, args.size, argv)
    }

    /** Runs [block] on a new thread with a stack big enough for managed code. */
    fun startThread(name: String, block: () -> Unit) {
        // A Kotlin exception escaping a thread would end the app: log it (crash log + console) instead.
        val thread = NSThread(block = {
            try {
                block()
            } catch (e: Throwable) {
                NativeCrashLog.record("Exception in thread $name", e)
            }
        })
        thread.name = name
        thread.stackSize = THREAD_STACK_BYTES
        thread.start()
    }

    /** Runs [block] on a big-stack thread and waits for it. Never call on the main thread of a running UI. */
    fun runAndWait(name: String, block: () -> Unit) {
        val done = dispatch_semaphore_create(0)
        startThread(name) {
            try {
                block()
            } finally {
                dispatch_semaphore_signal(done)
            }
        }
        dispatch_semaphore_wait(done, DISPATCH_TIME_FOREVER)
    }
}

/** A one-way pipe: managed code writes or reads one end, the app the other. */
class Pipe private constructor(val readFd: Int, val writeFd: Int) {
    fun writeText(text: String): Boolean {
        val bytes = text.encodeToByteArray()
        if (bytes.isEmpty()) return true
        var offset = 0
        bytes.usePinned { pinned ->
            while (offset < bytes.size) {
                val n = write(writeFd, pinned.addressOf(offset), (bytes.size - offset).convert())
                if (n <= 0) return false
                offset += n.toInt()
            }
        }
        return true
    }

    /** Blocks until data or end of stream; null at the end. */
    fun readChunk(buffer: ByteArray): ByteArray? {
        val n = buffer.usePinned { read(readFd, it.addressOf(0), buffer.size.convert()) }
        return if (n <= 0) null else buffer.copyOf(n.toInt())
    }

    fun closeRead() { close(readFd) }

    fun closeWrite() { close(writeFd) }

    companion object {
        fun open(): Pipe? = memScoped {
            val fds = allocArray<IntVar>(2)
            if (pipe(fds) != 0) null else Pipe(fds[0], fds[1])
        }
    }
}

/** Splits a byte stream into lines (UTF-8, \n or \r\n). */
internal class LineSplitter(private val onLine: (String) -> Unit) {
    private val pending = ArrayList<Byte>()

    fun feed(chunk: ByteArray) {
        for (b in chunk) {
            if (b == '\n'.code.toByte()) emit() else pending.add(b)
        }
    }

    fun finish() {
        if (pending.isNotEmpty()) emit()
    }

    private fun emit() {
        val line = pending.toByteArray().decodeToString().trimEnd('\r')
        pending.clear()
        onLine(line)
    }
}
