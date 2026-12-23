package com.tml.pockethoster.install

/**
 * Pure helpers that keep install and download progress steady on screen and in notifications:
 * one overall 0..1 value across a job's phases, a guard that never lets a bar go backwards, a
 * rate limit for UI and notification updates, and the pick of which queued jobs may run at once.
 */
object PhasedProgress {
    /**
     * Maps progress inside one phase onto that phase's [start]..[end] slice of the whole job.
     * Unknown progress ([inPhase] null) counts as the start of the slice.
     */
    fun overall(start: Double, end: Double, inPhase: Double?): Double {
        val f = (inPhase ?: 0.0).coerceIn(0.0, 1.0)
        return (start + (end - start) * f).coerceIn(0.0, 1.0)
    }

    /** Equal-weight average of [parts] (each 0..1); 0 for none. */
    fun combine(parts: List<Double>): Double =
        if (parts.isEmpty()) 0.0 else (parts.sumOf { it.coerceIn(0.0, 1.0) } / parts.size).coerceIn(0.0, 1.0)

    /** Whole percent, 0..100. */
    fun percent(fraction: Double): Int = (fraction.coerceIn(0.0, 1.0) * 100).toInt()
}

/**
 * Remembers the highest progress seen for one attempt so a bar never jumps back (a phase change,
 * a stale snapshot read from disk). [reset] starts a new attempt (a retry after a failure).
 * Not thread-safe; use it from one thread (the UI thread, or under a lock).
 */
class MonotonicProgress {
    var value: Double = 0.0
        private set

    fun update(next: Double): Double {
        val clamped = next.coerceIn(0.0, 1.0)
        if (clamped > value) value = clamped
        return value
    }

    fun reset(to: Double = 0.0) {
        value = to.coerceIn(0.0, 1.0)
    }
}

/**
 * Lets an update for a key through at most once per [intervalMillis], and always when [force]
 * is set (a phase change, the end of a job). Not thread-safe; callers synchronize.
 */
class UpdateThrottle(private val intervalMillis: Long) {
    private val last = HashMap<String, Long>()

    fun allow(key: String, nowMillis: Long, force: Boolean = false): Boolean {
        val previous = last[key]
        val ok = force || previous == null || nowMillis - previous >= intervalMillis || nowMillis < previous
        if (ok) last[key] = nowMillis
        return ok
    }

    fun forget(key: String) {
        last.remove(key)
    }
}

/**
 * Which queued items may start now: oldest first, at most [maxConcurrent] running in total, and
 * never two at once that share a [conflictKey] (the same component, or the same Linux distribution
 * whose package manager allows one job at a time).
 */
object ParallelQueue {
    const val DEFAULT_MAX_CONCURRENT = 3

    fun <T> startable(
        queued: List<T>,
        running: List<T>,
        maxConcurrent: Int,
        conflictKey: (T) -> String,
    ): List<T> {
        val free = maxConcurrent - running.size
        if (free <= 0) return emptyList()
        val busy = running.mapTo(HashSet()) { conflictKey(it) }
        val picked = ArrayList<T>()
        for (item in queued) {
            if (picked.size >= free) break
            val key = conflictKey(item)
            if (key in busy) continue
            busy += key
            picked += item
        }
        return picked
    }
}
