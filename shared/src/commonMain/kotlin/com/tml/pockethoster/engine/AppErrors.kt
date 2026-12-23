package com.tml.pockethoster.engine

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler

/**
 * Where UI code reports an exception it caught instead of letting it end the app. The iOS app points
 * [reporter] at its crash log + console (NativeCrashLog); elsewhere it is printed.
 */
object AppErrors {
    var reporter: ((String, Throwable) -> Unit)? = null

    fun report(context: String, e: Throwable) {
        try {
            val r = reporter
            if (r != null) r(context, e) else println("$context: ${e.stackTraceToString()}")
        } catch (_: Throwable) {
        }
    }

    /** For coroutine scopes the UI creates: logs an exception instead of crashing. */
    val handler: CoroutineExceptionHandler = CoroutineExceptionHandler { _, e -> report("Coroutine failed", e) }

    /** Runs [block]; an exception (other than cancellation) is reported, not rethrown. */
    suspend fun guard(context: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            report(context, e)
        }
    }
}
