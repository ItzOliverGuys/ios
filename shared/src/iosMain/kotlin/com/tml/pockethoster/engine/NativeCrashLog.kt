@file:OptIn(ExperimentalForeignApi::class)

package com.tml.pockethoster.engine

import com.tml.pockethoster.mono.native.tph_install_crash_log
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.cstr
import kotlinx.cinterop.memScoped

/** The app's own fatal-signal log (see tph_install_crash_log in mono.def). */
object NativeCrashLog {
    /** Call once, before the UI or Mono starts. [path] must be in a directory that exists. */
    fun install(path: String) = memScoped {
        tph_install_crash_log(path.cstr.getPointer(this))
    }
}
