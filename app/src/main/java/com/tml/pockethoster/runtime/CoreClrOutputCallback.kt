package com.tml.pockethoster.runtime

/**
 * Invoked from native CoreCLR stdout/stderr reader threads in [CoreClrNativeHost].
 */
fun interface CoreClrOutputCallback {
    fun onOutputLine(line: String, isError: Boolean)
}
