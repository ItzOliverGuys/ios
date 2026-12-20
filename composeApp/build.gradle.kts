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

kotlin {
    listOf(iosArm64(), iosSimulatorArm64()).forEach { target: KotlinNativeTarget ->
        val nativeDir = File(rootDir, "shared/build/mono-runtime/${monoRids.getValue(target.name)}/runtimes/${monoRids.getValue(target.name)}/native")
        target.binaries.framework {
            baseName = "ComposeApp"
            // Dynamic: it links libmonosgen-2.0.dylib (embedded in the app's Frameworks folder).
            isStatic = false
            linkerOpts("-L${nativeDir.absolutePath}", "-lmonosgen-2.0")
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
