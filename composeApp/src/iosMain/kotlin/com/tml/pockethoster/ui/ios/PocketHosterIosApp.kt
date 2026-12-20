package com.tml.pockethoster.ui.ios

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.tml.pockethoster.engine.DarwinPaths
import com.tml.pockethoster.engine.Engine
import com.tml.pockethoster.ui.app.PocketHosterApp

/**
 * The iOS app: the shared Compose UI (:sharedUi, the same theme, navigation and screens as the
 * Android app) on the in-process Darwin engine. Features iOS can't host yet show disabled.
 */
@Composable
fun PocketHosterIosApp(engine: Engine) {
    val platform = remember { IosAppPlatform(DarwinPaths.default()) }
    PocketHosterApp(engine = engine, platform = platform)
}
