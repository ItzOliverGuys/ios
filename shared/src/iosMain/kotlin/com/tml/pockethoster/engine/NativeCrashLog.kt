@file:OptIn(ExperimentalForeignApi::class, ExperimentalNativeApi::class)

package com.tml.pockethoster.engine

import com.tml.pockethoster.mono.native.tph_install_crash_log
import kotlin.concurrent.AtomicReference
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.setUnhandledExceptionHook
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSLocale
import platform.posix.fclose
import platform.posix.fflush
import platform.posix.fopen
import platform.posix.fputs

/**
 * The app's crash log (Documents/tML Pocket Hoster/crash.log):
 * - fatal native signals (tph_install_crash_log in mono.def), and
 * - Kotlin exceptions nothing caught: exception class, message and full stack. An exception that
 *   escapes to the top of a thread still ends the app after it is written; one that escapes a
 *   coroutine (kotlinx.coroutines hands it to the unhandled-exception hook) is logged and the app
 *   keeps running.
 * Each recorded exception also goes to the console (the running server's console, else every
 * server's) through [setConsoleSink].
 */
object NativeCrashLog {
    private val logPath = AtomicReference("")
    private val consoleSink = AtomicReference<((String) -> Unit)?>(null)
    private val installed = AtomicReference(false)

    /** Call once, before the UI or Mono starts. [path] must be in a directory that exists. */
    fun install(path: String) {
        tph_install_crash_log(path)
        logPath.value = path
        if (installed.compareAndSet(false, true)) {
            setUnhandledExceptionHook { e -> record("Unhandled exception", e) }
            AppErrors.reporter = { context, e -> record(context, e) }
        }
    }

    /** Where recorded exceptions are also shown (one call per line). */
    fun setConsoleSink(sink: ((String) -> Unit)?) {
        consoleSink.value = sink
    }

    /** Writes [e] (class, message, stack, causes) to the crash log and the console. Never throws. */
    fun record(context: String, e: Throwable) {
        val text = try {
            "$context on thread ${currentThreadName()}: ${e::class.qualifiedName ?: e::class.simpleName}: ${e.message}\n" +
                e.stackTraceToString()
        } catch (_: Throwable) {
            "$context: ${e.message}"
        }
        try {
            val path = logPath.value
            if (path.isNotEmpty()) {
                val f = fopen(path, "a")
                if (f != null) {
                    fputs("\n=== PocketHoster app exception ${stamp()} ===\n$text\n=== end exception ===\n", f)
                    fflush(f)
                    fclose(f)
                }
            }
        } catch (_: Throwable) {
        }
        try {
            val sink = consoleSink.value
            if (sink != null) {
                text.lineSequence().filter { it.isNotBlank() }.take(MAX_CONSOLE_LINES).forEach { sink("[app] $it") }
            }
        } catch (_: Throwable) {
        }
    }

    private fun currentThreadName(): String = try {
        val t = platform.Foundation.NSThread.currentThread
        t.name?.takeIf { it.isNotEmpty() } ?: if (t.isMainThread) "main" else "unnamed"
    } catch (_: Throwable) {
        "?"
    }

    private fun stamp(): String = try {
        val f = NSDateFormatter()
        f.locale = NSLocale(localeIdentifier = "en_US_POSIX")
        f.dateFormat = "yyyy-MM-dd HH:mm:ss"
        f.stringFromDate(NSDate())
    } catch (_: Throwable) {
        ""
    }

    private const val MAX_CONSOLE_LINES = 40
}
