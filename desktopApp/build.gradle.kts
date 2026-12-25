import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":shared"))
    implementation(project(":sharedUi"))
    implementation(compose.desktop.currentOs)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.9.0")
    // Extracts Linux .tar.gz archives (frpc and Microsoft .NET 8 runtime) with Unix permissions.
    implementation("org.apache.commons:commons-compress:1.28.0")
    // Parses GitHub and Microsoft .NET 8 release metadata JSON.
    implementation("org.json:json:20250517")

    testImplementation("junit:junit:4.13.2")
}

compose.desktop {
    application {
        mainClass = "com.tml.pockethoster.desktop.MainKt"

        nativeDistributions {
            targetFormats(TargetFormat.Exe, TargetFormat.Deb)
            packageName = "tML Pocket Hoster"
            packageVersion = "1.0.0"
            description = "Host Terraria and tModLoader dedicated servers natively on PC with GC tuning and built-in frp Public IP."
            vendor = "tML Pocket Hoster"
            includeAllModules = true

            windows {
                menu = true
                shortcut = true
                perUserInstall = true
                dirChooser = true
                upgradeUuid = "7a4f2c91-8b3d-4e52-9c14-1d6e8f2a903b"
                iconFile.set(project.file("icons/icon.ico"))
            }

            linux {
                packageName = "tml-pocket-hoster"
                menuGroup = "Game"
                shortcut = true
                iconFile.set(project.file("icons/icon.png"))
            }
        }
    }
}
