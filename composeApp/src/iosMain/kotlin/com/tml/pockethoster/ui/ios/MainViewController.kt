package com.tml.pockethoster.ui.ios

import androidx.compose.ui.window.ComposeUIViewController
import com.tml.pockethoster.engine.DarwinEngine
import com.tml.pockethoster.engine.DarwinSelfTest
import platform.UIKit.UIViewController

private val engine by lazy { DarwinEngine() }

/** The iOS app's root view controller (called from Swift as MainViewControllerKt.MainViewController()). */
fun MainViewController(): UIViewController = ComposeUIViewController { PocketHosterIosApp(engine) }

/** Runs the embedded-runtime self-test and returns the process exit code (Swift calls this for `--tph-selftest`). */
fun runDarwinSelfTest(): Int = DarwinSelfTest.runAndReport()

/** CI experiment: installs and starts vanilla Terraria [version] (Swift calls this for `--tph-terraria-trial <version>`). */
fun runTerrariaTrial(version: String): Int = DarwinSelfTest.runTerrariaTrial(version)
