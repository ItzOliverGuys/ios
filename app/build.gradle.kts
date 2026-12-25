import java.io.File
import java.net.URI
import java.util.Properties
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val targetAbiProp = (findProperty("targetAbi") as String?)?.trim().orEmpty().ifEmpty { "universal" }

val requestedAbis: List<String> = when (targetAbiProp) {
    "all" -> listOf("arm64-v8a", "armeabi-v7a")
    "arm64-v8a" -> listOf("arm64-v8a")
    "armeabi-v7a" -> listOf("armeabi-v7a")
    "x86_64" -> listOf("x86_64")
    else -> listOf("arm64-v8a", "armeabi-v7a", "x86_64")
}

val generatedWorkshopAssetsDir = layout.buildDirectory.dir("generated/workshop/assets")

android {
    namespace = "com.tml.pockethoster"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.tml.pockethoster"
        minSdk = 26
        targetSdk = 36
        versionCode = 7
        versionName = "0.6.2"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField("String", "TARGET_ABI", "\"$targetAbiProp\"")

        ndk {
            abiFilters += requestedAbis
        }
    }

    sourceSets {
        getByName("main") {
            assets.srcDir(generatedWorkshopAssetsDir)
        }
    }

    val releaseKeystorePath = System.getenv("POCKETHOSTER_KEYSTORE_PATH")?.takeIf { it.isNotBlank() }
    val releaseKeystorePassword = System.getenv("POCKETHOSTER_KEYSTORE_PASSWORD")?.takeIf { it.isNotBlank() }
    val releaseKeyAlias = System.getenv("POCKETHOSTER_KEY_ALIAS")?.takeIf { it.isNotBlank() }
    val releaseKeyPassword = System.getenv("POCKETHOSTER_KEY_PASSWORD")?.takeIf { it.isNotBlank() }
    val hasReleaseSigning = releaseKeystorePath != null &&
        File(releaseKeystorePath).isFile &&
        releaseKeystorePassword != null &&
        releaseKeyAlias != null &&
        releaseKeyPassword != null
    val minifyReleaseProp = ((findProperty("minifyRelease") as String?) ?: "false").toBoolean()

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = File(releaseKeystorePath!!)
                storePassword = releaseKeystorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            // Non-debuggable release build removes ART JDWP overhead & Compose debug tracing.
            // Uses persistent release keystore when POCKETHOSTER_KEYSTORE_* env vars are supplied,
            // falling back to debug signing on fork/PR builds without secrets.
            isDebuggable = false
            isMinifyEnabled = minifyReleaseProp
            if (minifyReleaseProp) {
                proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            }
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    lint {
        checkReleaseBuilds = false
    }

    packaging {
        // libproot.so and libproot-loader.so (built by native/proot/build-proot.sh, placed in
        // src/main/jniLibs/arm64-v8a by CI) are executables, not libraries the app loads. They
        // must be extracted to nativeLibraryDir at install time, the only app folder Android 10+
        // lets an app execute files from (W^X), so legacy (extracted) packaging is required.
        jniLibs {
            useLegacyPackaging = true
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            // commons-compress, commons-io and commons-lang3 each ship these.
            excludes += "/META-INF/{LICENSE.txt,NOTICE.txt}"
            excludes += "/META-INF/versions/*/module-info.class"
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

val syncWorkshopBridge by tasks.registering {
    group = "workshop"
    description = "Packages compiled SteamKit2 Workshop bridge assemblies into assets/workshop/workshop.zip."

    val publishDir = rootProject.file("workshop-bridge/publish")
    val outAssetsDir = generatedWorkshopAssetsDir

    // Rebuild the bundle if the bridge was published after an initial UI-only build.
    inputs.files(fileTree(publishDir) { include("*.dll", "*.json") })
    outputs.dir(outAssetsDir)

    doLast {
        val assetsRoot = outAssetsDir.get().asFile
        assetsRoot.deleteRecursively()
        val workshopDir = File(assetsRoot, "workshop").apply { mkdirs() }
        val manifest = Properties()

        val entryDll = File(publishDir, "PocketHoster.Workshop.dll")
        if (entryDll.isFile) {
            val zipOutFile = File(workshopDir, "workshop.zip")
            var dllCount = 0
            ZipOutputStream(zipOutFile.outputStream().buffered()).use { zos ->
                publishDir.listFiles()
                    ?.filter { it.isFile && (it.name.endsWith(".dll") || it.name.endsWith(".json")) }
                    ?.sortedBy { it.name }
                    ?.forEach { f ->
                        zos.putNextEntry(ZipEntry(f.name))
                        f.inputStream().use { input -> input.copyTo(zos) }
                        zos.closeEntry()
                        if (f.name.endsWith(".dll")) dllCount++
                    }
            }
            manifest.setProperty("bundled", "true")
            manifest.setProperty("dllCount", dllCount.toString())
            logger.lifecycle("Bundled PocketHoster.Workshop bridge ($dllCount assemblies)")
        } else {
            manifest.setProperty("bundled", "false")
            logger.lifecycle("workshop-bridge/publish not found; skipping Workshop bridge bundling")
        }
        File(workshopDir, "manifest.properties").outputStream().use { manifest.store(it, null) }
    }
}

tasks.matching { task ->
    task.name != "syncWorkshopBridge" &&
        !task.name.contains("UnitTest") && (
            task.name.endsWith("Assets") ||
                task.name.endsWith("JniLibFolders") ||
                task.name.contains("Lint") ||
                task.name.contains("SourceSetPaths")
            )
}.configureEach {
    dependsOn(syncWorkshopBridge)
}

dependencies {
    // Platform-free core shared with the iOS app (Kotlin Multiplatform).
    implementation(project(":shared"))
    // The app's UI in Compose Multiplatform (theme, components, screens), shared with iOS.
    implementation(project(":sharedUi"))

    implementation("androidx.core:core-ktx:1.15.0")
    implementation(platform("androidx.compose:compose-bom:2025.12.01"))
    implementation("androidx.activity:activity-compose:1.12.4")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    // tar.gz and zip extraction with symlinks, hard links and Unix modes (Installations).
    implementation("org.apache.commons:commons-compress:1.28.0")

    debugImplementation("androidx.compose.ui:ui-tooling")

    testImplementation("junit:junit:4.13.2")
    // Real org.json for JVM unit tests (android.jar only has stubs that throw).
    testImplementation("org.json:json:20250517")

    androidTestImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:core:1.7.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
}
