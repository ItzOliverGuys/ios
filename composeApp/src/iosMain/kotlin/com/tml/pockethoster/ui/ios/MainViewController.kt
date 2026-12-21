package com.tml.pockethoster.ui.ios

import androidx.compose.ui.window.ComposeUIViewController
import com.tml.pockethoster.engine.DarwinEngine
import com.tml.pockethoster.engine.DarwinFs
import com.tml.pockethoster.engine.DarwinPaths
import com.tml.pockethoster.engine.DarwinSelfTest
import com.tml.pockethoster.engine.NativeCrashLog
import platform.UIKit.UIViewController

private val engine by lazy { DarwinEngine() }

/** Installs the fatal-signal crash log at launch, before the UI or the server can crash. */
fun installCrashLog() {
    val paths = DarwinPaths.default()
    DarwinFs.mkdirs(paths.serversRoot)
    NativeCrashLog.install(paths.crashLogFile)
}

/** The iOS app's root view controller (called from Swift as MainViewControllerKt.MainViewController()). */
fun MainViewController(): UIViewController = ComposeUIViewController { PocketHosterIosApp(engine) }

/** Runs the embedded-runtime self-test and returns the process exit code (Swift calls this for `--tph-selftest`). */
fun runDarwinSelfTest(): Int = DarwinSelfTest.runAndReport()

/** CI experiment: installs and starts vanilla Terraria [version] (Swift calls this for `--tph-terraria-trial <version>`). */
fun runTerrariaTrial(version: String): Int = DarwinSelfTest.runTerrariaTrial(version)
