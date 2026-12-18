package com.tml.pockethoster.data

/** One item that a multi-item operation could not complete, with a readable reason. */
data class BatchFailure(
    val name: String,
    val message: String,
    val error: Throwable? = null,
)

/**
 * The outcome of a multi-item operation (copy, move, delete, ZIP). Each requested item ends up
 * in exactly one list: [succeeded] or [failed]. Items are processed one by one, so a failure
 * never hides the items that did complete, and nothing is reported as fully done unless every
 * item was. This is not a transaction: items that succeeded stay done when a later one fails.
 */
data class BatchResult<T>(
    val succeeded: List<T>,
    val failed: List<BatchFailure>,
) {
    val total: Int get() = succeeded.size + failed.size
    val isComplete: Boolean get() = failed.isEmpty()
    val isPartial: Boolean get() = succeeded.isNotEmpty() && failed.isNotEmpty()
    val allFailed: Boolean get() = succeeded.isEmpty() && failed.isNotEmpty()

    /** True when any item failed because storage permission was denied or revoked. */
    val hasPermissionFailure: Boolean get() = failed.any { it.error is SecurityException }
}

/**
 * Result of archiving several items. [archive] is the created ZIP, or null when no item could
 * be read (nothing is created then). [items] lists the top-level item names that went into the
 * archive and the ones that were left out with their reason.
 */
data class ZipResult(
    val archive: SharedDocument?,
    val items: BatchResult<String>,
)

/** A readable reason for [error], used in batch results and snackbars. */
fun failureMessage(error: Throwable): String = when (error) {
    is SecurityException -> "storage permission was denied or revoked"
    else -> error.message?.takeIf { it.isNotBlank() } ?: (error::class.simpleName ?: "unknown error")
}

/**
 * Summarises failed items for a snackbar, e.g. `a.txt (No space left), b (…) and 2 more`.
 * At most [limit] items are named.
 */
fun describeFailures(failed: List<BatchFailure>, limit: Int = 2): String {
    if (failed.isEmpty()) return ""
    val named = failed.take(limit).joinToString(", ") { "${it.name} (${it.message})" }
    val rest = failed.size - limit
    return if (rest > 0) "$named and $rest more" else named
}
