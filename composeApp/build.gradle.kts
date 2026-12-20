import java.io.File
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget

plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("org.jetbrains.kotlin.plugin.compose")
}

// The iOS app's Compose Multiplatform UI. iOS targets only for now, so the Android app's own
// Compose (androidx BOM) is untouched; an Android target can join later.
val composeVersion = "1.10.3"
val composeMaterial3Version = "1.10.0-alpha05"

val monoRids = mapOf("iosArm64" to "ios-arm64", "iosSimulatorArm64" to "iossimulator-arm64")

kotlin {
    listOf(iosArm64(), iosSimulatorArm64()).forEach { target: KotlinNativeTarget ->
        val nativeDir = File(rootDir, "shared/build/mono-runtime/${monoRids.getValue(target.name)}/runtimes/${monoRids.getValue(target.name)}/native")
        target.binaries.framework {
            baseName = "ComposeApp"
            // Dynamic: it links libmonosgen-2.0.dylib (embedded in the app's Frameworks folder).
            isStatic = false
            linkerOpts("-L${nativeDir.absolutePath}", "-lmonosgen-2.0", "-rpath", "@executable_path/Frameworks")
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(project(":shared"))
            implementation("org.jetbrains.compose.runtime:runtime:$composeVersion")
            implementation("org.jetbrains.compose.foundation:foundation:$composeVersion")
            implementation("org.jetbrains.compose.ui:ui:$composeVersion")
            implementation("org.jetbrains.compose.material3:material3:$composeMaterial3Version")
        }
    }
}

monoRids.keys.forEach { targetName ->
    val cap = targetName.replaceFirstChar { it.uppercase() }
    tasks.matching { it.name.startsWith("link") && it.name.endsWith(cap) }.configureEach {
        dependsOn(":shared:downloadMonoRuntime$cap")
    }
}
