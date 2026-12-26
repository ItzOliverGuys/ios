import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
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

val generatedWorkshopResDir = layout.buildDirectory.dir("generated/workshop/resources")
val workshopPublishDir = rootProject.layout.projectDirectory.dir("workshop-bridge/publish").asFile

val bundleWorkshopBridge by tasks.registering {
    group = "build"
    description = "Packages workshop-bridge/publish into a classpath resource ZIP for Desktop Steam Workshop."
    outputs.dir(generatedWorkshopResDir)
    doLast {
        val outDir = generatedWorkshopResDir.get().asFile
        outDir.mkdirs()
        val outZip = File(outDir, "workshop-bridge.zip")
        if (!workshopPublishDir.isDirectory || !File(workshopPublishDir, "PocketHoster.Workshop.dll").isFile) {
            logger.lifecycle("workshop-bridge/publish not found; skipping Desktop Workshop bridge bundling")
            outZip.delete()
            return@doLast
        }
        val files = workshopPublishDir.listFiles()
            ?.filter { it.isFile && (it.name.endsWith(".dll") || it.name.endsWith(".json")) }
            ?.sortedBy { it.name }
            .orEmpty()
        ZipOutputStream(outZip.outputStream()).use { zos ->
            for (f in files) {
                zos.putNextEntry(ZipEntry(f.name))
                f.inputStream().use { it.copyTo(zos) }
                zos.closeEntry()
            }
        }
        logger.lifecycle("Bundled ${files.size} Workshop bridge files into ${outZip.name}")
    }
}

sourceSets {
    main {
        resources.srcDir(generatedWorkshopResDir)
    }
}

tasks.named("processResources") {
    dependsOn(bundleWorkshopBridge)
}

dependencies {
    implementation(project(":shared"))
    implementation(project(":sharedUi"))
    implementation(compose.desktop.currentOs)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.9.0")
    // Extracts Linux .tar.gz archives (frpc and Microsoft .NET 8 runtime) with Unix permissions.
    implementation("org.apache.commons:commons-compress:1.28.0")
    // Parses GitHub, Steam Workshop, Cloud Sync, and Microsoft .NET 8 release metadata JSON.
    implementation("org.json:json:20250517")
    // Native Windows DWM title bar theming (dark mode + exact theme caption colors on Win 10/11).
    implementation("net.java.dev.jna:jna:5.15.0")

    testImplementation("junit:junit:4.13.2")
}

compose.desktop {
    application {
        mainClass = "com.tml.pockethoster.desktop.MainKt"
        jvmArgs(
            "-Xms24m",
            "-Xmx128m",
            "-XX:+UseSerialGC",
            "-XX:MaxMetaspaceSize=96m",
            "-XX:MinHeapFreeRatio=10",
            "-XX:MaxHeapFreeRatio=20",
            "-XX:TieredStopAtLevel=1",
        )

        nativeDistributions {
            targetFormats(TargetFormat.Exe, TargetFormat.Deb)
            packageName = "tML Pocket Hoster"
            packageVersion = "1.0.0"
            description = "Host Terraria and tModLoader dedicated servers natively on PC with GC tuning, Steam Workshop, Cloud Sync, and frp Public IP."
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
