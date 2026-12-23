import java.io.File
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget

plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("org.jetbrains.kotlin.plugin.compose")
    // Packages :sharedUi's Compose resources (strings, logo) into the iOS framework.
    id("org.jetbrains.compose")
}

// The iOS app: its framework, entry points and launch-argument hooks. The UI itself is the shared
// Compose Multiplatform UI in :sharedUi (also used by the Android app).
val composeVersion = "1.10.3"

val monoRids = mapOf("iosArm64" to "ios-arm64", "iosSimulatorArm64" to "iossimulator-arm64")

// The in-app frpc (Public IP relay): native/frpc-ios/build-ios.sh (CI, needs Go) builds a static library
// per SDK. When it is there it is force-loaded into the framework; without it the app builds anyway and
// hides Public IP (the Kotlin side finds frpc with dlsym).
val frpcSdks = mapOf("iosArm64" to "iphoneos", "iosSimulatorArm64" to "iphonesimulator")
val frpcSymbols = listOf("tph_frpc_start", "tph_frpc_stop", "tph_frpc_state", "tph_frpc_last_error", "tph_frpc_version")

kotlin {
    listOf(iosArm64(), iosSimulatorArm64()).forEach { target: KotlinNativeTarget ->
        val nativeDir = File(rootDir, "shared/build/mono-runtime/${monoRids.getValue(target.name)}/runtimes/${monoRids.getValue(target.name)}/native")
        target.binaries.framework {
            baseName = "ComposeApp"
            // Dynamic: it links libmonosgen-2.0.dylib (embedded in the app's Frameworks folder).
            isStatic = false
            linkerOpts("-L${nativeDir.absolutePath}", "-lmonosgen-2.0")
            val frpcLib = File(rootDir, "native/frpc-ios/out/${frpcSdks.getValue(target.name)}/libfrpc.a")
            if (frpcLib.isFile) {
                // Kotlin/Native passes these to ld64 directly (no -Wl, prefix).
                linkerOpts("-force_load", frpcLib.absolutePath, "-framework", "CoreFoundation", "-framework", "Security", "-lresolv")
                frpcSymbols.forEach { linkerOpts("-u", "_$it") }
            }
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(project(":shared"))
            implementation(project(":sharedUi"))
            implementation("org.jetbrains.compose.runtime:runtime:$composeVersion")
            implementation("org.jetbrains.compose.foundation:foundation:$composeVersion")
            implementation("org.jetbrains.compose.ui:ui:$composeVersion")
        }
    }
}

monoRids.keys.forEach { targetName ->
    val cap = targetName.replaceFirstChar { it.uppercase() }
    tasks.matching { it.name.startsWith("link") && it.name.endsWith(cap) }.configureEach {
        dependsOn(":shared:downloadMonoRuntime$cap")
    }
}
