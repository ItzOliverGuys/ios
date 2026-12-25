import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("com.android.library")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
}

// The app's UI in Compose Multiplatform: theme, reusable components and (step by step) the
// screens, used by both the Android app (:app) and the iOS app (:composeApp). Platform pieces
// (Android services, the Rust GLES backdrop, file pickers, intents) stay behind expect/actual or
// interfaces each app passes in.
//
// Versions: Compose Multiplatform 1.10.3. Material 3 is 1.9.0 on purpose: on Android it maps to
// androidx.compose.material3 1.4.0, which is what the app's Compose BOM already uses.
val composeVersion = "1.10.3"
val composeMaterial3Version = "1.9.0"
val composeIconsVersion = "1.7.3"

kotlin {
    androidTarget {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    jvm("desktop") {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }
    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain.dependencies {
            api(project(":shared"))
            api("org.jetbrains.compose.runtime:runtime:$composeVersion")
            api("org.jetbrains.compose.foundation:foundation:$composeVersion")
            api("org.jetbrains.compose.ui:ui:$composeVersion")
            api("org.jetbrains.compose.material3:material3:$composeMaterial3Version")
            api("org.jetbrains.compose.material:material-icons-extended:$composeIconsVersion")
            api("org.jetbrains.compose.components:components-resources:$composeVersion")
        }
    }
}

compose.resources {
    publicResClass = true
    packageOfResClass = "com.tml.pockethoster.ui.res"
    generateResClass = always
}

android {
    namespace = "com.tml.pockethoster.sharedui"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
