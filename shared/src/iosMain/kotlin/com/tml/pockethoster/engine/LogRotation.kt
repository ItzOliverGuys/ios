package com.tml.pockethoster.engine

import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSLocale

/**
 * Keeps earlier console logs: at each server start the previous logs/latest.log moves to
 * logs/old/<that run's start time, yyyy-MM-dd_HH-mm-ss>.log, and only the newest [KEEP] stay.
 */
object LogRotation {
    const val KEEP = 20
    const val OLD_DIR = "old"

    /** Moves [latestLog] (if any) into [logsDir]/old/. Returns a note for the console, or null. */
    fun rotate(logsDir: String, latestLog: String): String? {
        if (!DarwinFs.exists(latestLog)) return null
        if ((DarwinFs.size(latestLog) ?: 0L) == 0L) {
            DarwinFs.remove(latestLog)
            return null
        }
        val oldDir = "$logsDir/$OLD_DIR"
        DarwinFs.mkdirs(oldDir)
        val started = DarwinFs.creationDate(latestLog) ?: NSDate()
        val formatter = NSDateFormatter()
        formatter.locale = NSLocale(localeIdentifier = "en_US_POSIX")
        formatter.dateFormat = "yyyy-MM-dd_HH-mm-ss"
        val target = DarwinFs.uniqueChild(oldDir, "${formatter.stringFromDate(started)}.log")
        val moved = DarwinFs.move(latestLog, target)
        val names = DarwinFs.list(oldDir).filter { it.endsWith(".log") }.sorted()
        if (names.size > KEEP) names.take(names.size - KEEP).forEach { DarwinFs.remove("$oldDir/$it") }
        return if (moved) "Previous log kept as logs/$OLD_DIR/${target.substringAfterLast('/')} (newest $KEEP kept)" else null
    }
}
