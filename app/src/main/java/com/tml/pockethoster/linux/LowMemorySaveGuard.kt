package com.tml.pockethoster.linux

/**
 * Decides when to issue an automatic protective `save` command before Android's Low Memory Killer
 * or the .NET GC hard limit terminates a running server. Pure Kotlin; unit-tested.
 */
class LowMemorySaveGuard(
    private val highRssRatio: Double = DEFAULT_HIGH_RSS_RATIO,
    private val requiredConsecutiveSamples: Int = DEFAULT_CONSECUTIVE_SAMPLES,
    private val cooldownMillis: Long = DEFAULT_COOLDOWN_MS,
) {
    private var consecutiveHighSamples = 0
    private var lastSaveAtMillis = Long.MIN_VALUE

    @Synchronized
    fun reset() {
        consecutiveHighSamples = 0
        lastSaveAtMillis = Long.MIN_VALUE
    }

    /**
     * Evaluates a telemetry RSS sample against the server's configured [memoryLimitMb].
     * Returns true when usage stays at or above [highRssRatio] for [requiredConsecutiveSamples]
     * consecutive polls and the cooldown has elapsed.
     */
    @Synchronized
    fun evaluateRss(rssBytes: Long, memoryLimitMb: Int, nowMillis: Long): Boolean {
        if (rssBytes <= 0L || memoryLimitMb <= 0) {
            consecutiveHighSamples = 0
            return false
        }
        val limitBytes = memoryLimitMb.toLong() * 1024L * 1024L
        val ratio = rssBytes.toDouble() / limitBytes.toDouble()
        if (ratio < highRssRatio) {
            consecutiveHighSamples = 0
            return false
        }
        consecutiveHighSamples++
        if (consecutiveHighSamples < requiredConsecutiveSamples) return false
        if (!cooldownElapsed(nowMillis)) return false
        lastSaveAtMillis = nowMillis
        consecutiveHighSamples = 0
        return true
    }

    /**
     * Evaluates an Android `ComponentCallbacks2.onTrimMemory(level)` signal.
     * Triggers on `TRIM_MEMORY_RUNNING_LOW` (10), `TRIM_MEMORY_RUNNING_CRITICAL` (15),
     * or `TRIM_MEMORY_COMPLETE` (80) while honoring the cooldown.
     */
    @Synchronized
    fun shouldSaveOnTrimMemory(trimLevel: Int, nowMillis: Long): Boolean {
        val urgent = trimLevel == TRIM_RUNNING_LOW ||
            trimLevel == TRIM_RUNNING_CRITICAL ||
            trimLevel >= TRIM_COMPLETE
        if (!urgent || !cooldownElapsed(nowMillis)) return false
        lastSaveAtMillis = nowMillis
        consecutiveHighSamples = 0
        return true
    }

    private fun cooldownElapsed(nowMillis: Long): Boolean =
        lastSaveAtMillis == Long.MIN_VALUE || (nowMillis - lastSaveAtMillis) >= cooldownMillis

    companion object {
        const val DEFAULT_HIGH_RSS_RATIO = 0.85
        const val DEFAULT_CONSECUTIVE_SAMPLES = 2
        const val DEFAULT_COOLDOWN_MS = 180_000L

        // Standard ComponentCallbacks2 constants duplicated as pure ints for JVM unit tests
        const val TRIM_RUNNING_LOW = 10
        const val TRIM_RUNNING_CRITICAL = 15
        const val TRIM_COMPLETE = 80
    }
}
