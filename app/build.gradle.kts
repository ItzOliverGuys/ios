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
val bundleCoreClrProp = ((findProperty("bundleCoreClr") as String?) ?: "false").toBoolean()
val coreClrVersionArm64 = (findProperty("coreClrVersionArm64") as String?)?.trim().orEmpty().ifEmpty { "10.0.16" }
val coreClrVersionArm64Net11 = (findProperty("coreClrVersionArm64Net11") as String?)?.trim().orEmpty().ifEmpty { "11.0.0" }
val coreClrVersionArm32 = (findProperty("coreClrVersionArm32") as String?)?.trim().orEmpty().ifEmpty { "11.0.0" }

val requestedAbis: List<String> = when (targetAbiProp) {
    "all" -> listOf("arm64-v8a", "armeabi-v7a")
    "arm64-v8a" -> listOf("arm64-v8a")
    "armeabi-v7a" -> listOf("armeabi-v7a")
    "x86_64" -> listOf("x86_64")
    else -> listOf("arm64-v8a", "armeabi-v7a", "x86_64")
}

val generatedCoreClrRoot = layout.buildDirectory.dir("generated/coreclr")
val generatedJniLibsDir = generatedCoreClrRoot.map { it.dir("jniLibs") }
val generatedAssetsDir = generatedCoreClrRoot.map { it.dir("assets") }
val generatedWorkshopAssetsDir = layout.buildDirectory.dir("generated/workshop/assets")

android {
    namespace = "com.tml.pockethoster"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.tml.pockethoster"
        minSdk = 26
        targetSdk = 36
        versionCode = 5
        versionName = "0.5.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField("String", "TARGET_ABI", "\"$targetAbiProp\"")
        buildConfigField("boolean", "CORECLR_BUNDLED", bundleCoreClrProp.toString())
        buildConfigField("String", "CORECLR_VERSION_ARM64", "\"$coreClrVersionArm64\"")
        buildConfigField("String", "CORECLR_VERSION_ARM64_NET11", "\"$coreClrVersionArm64Net11\"")
        buildConfigField("String", "CORECLR_VERSION_ARM32", "\"$coreClrVersionArm32\"")

        ndk {
            abiFilters += requestedAbis
        }

        externalNativeBuild {
            cmake {
                cppFlags += listOf("-std=c++17", "-fexceptions")
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
        }
    }

    sourceSets {
        getByName("main") {
            jniLibs.srcDir(generatedJniLibsDir)
            assets.srcDir(generatedAssetsDir)
            assets.srcDir(generatedWorkshopAssetsDir)
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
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

val syncCoreClrRuntime by tasks.registering {
    group = "coreclr"
    description = "Optionally bundles Microsoft Android CoreCLR NuGet pack(s) when -PbundleCoreClr=true."

    val cacheDir = layout.buildDirectory.dir("coreclr-nuget-cache")
    val outJniDir = generatedJniLibsDir
    val outAssetsDir = generatedAssetsDir

    outputs.dir(outJniDir)
    outputs.dir(outAssetsDir)

    doLast {
        val jniRoot = outJniDir.get().asFile
        val assetsRoot = outAssetsDir.get().asFile
        jniRoot.deleteRecursively()
        assetsRoot.deleteRecursively()

        val coreClrAssetsDir = File(assetsRoot, "coreclr").apply { mkdirs() }
        val runtimeInfo = Properties()
        runtimeInfo.setProperty("bundled", bundleCoreClrProp.toString())
        runtimeInfo.setProperty("abis", requestedAbis.joinToString(","))

        if (!bundleCoreClrProp) {
            File(coreClrAssetsDir, "runtime-info.properties").outputStream().use {
                runtimeInfo.store(it, "Slim APK mode: CoreCLR downloads on demand in Profile -> Android CoreCLR Runtime.")
            }
            return@doLast
        }

        val nugetCache = cacheDir.get().asFile.apply { mkdirs() }
        val skipDebugNative = setOf("libmscordaccore.so", "libmscordbi.so")

        for (abi in requestedAbis) {
            val (rid, version) = when (abi) {
                "arm64-v8a" -> "android-arm64" to coreClrVersionArm64
                "armeabi-v7a" -> "android-arm" to coreClrVersionArm32
                else -> continue
            }

            val pkgId = "microsoft.netcore.app.runtime.$rid"
            val nupkgFile = File(nugetCache, "$pkgId.$version.nupkg")
            if (!nupkgFile.isFile || nupkgFile.length() == 0L) {
                val url = "https://api.nuget.org/v3-flatcontainer/$pkgId/$version/$pkgId.$version.nupkg"
                logger.lifecycle("Downloading CoreCLR pack ($abi): $url")
                val tmpFile = File(nugetCache, "$pkgId.$version.nupkg.part")
                URI(url).toURL().openStream().use { input ->
                    tmpFile.outputStream().use { output ->
                        input.copyTo(output, bufferSize = 64 * 1024)
                    }
                }
                if (!tmpFile.renameTo(nupkgFile)) {
                    tmpFile.copyTo(nupkgFile, overwrite = true)
                    tmpFile.delete()
                }
            }

            val abiJniDir = File(jniRoot, abi).apply { mkdirs() }
            val abiAssetDir = File(coreClrAssetsDir, abi).apply { mkdirs() }
            val bclZipFile = File(abiAssetDir, "bcl.zip")

            var nativeCount = 0
            var dllCount = 0

            ZipFile(nupkgFile).use { zip ->
                ZipOutputStream(bclZipFile.outputStream().buffered()).use { bclOut ->
                    val nativePrefix = "runtimes/$rid/native/"
                    val libPrefix = "runtimes/$rid/lib/"
                    val seenDlls = HashSet<String>()

                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        if (entry.isDirectory) continue
                        val name = entry.name

                        if (name.startsWith(nativePrefix)) {
                            val fileName = name.substringAfterLast('/')
                            if (fileName.startsWith("lib") &&
                                fileName.endsWith(".so") &&
                                fileName !in skipDebugNative
                            ) {
                                val outFile = File(abiJniDir, fileName)
                                zip.getInputStream(entry).use { input ->
                                    outFile.outputStream().use { output -> input.copyTo(output) }
                                }
                                nativeCount++
                            }
                        } else if (name.startsWith(libPrefix) && name.endsWith(".dll")) {
                            val fileName = name.substringAfterLast('/')
                            if (seenDlls.add(fileName)) {
                                bclOut.putNextEntry(ZipEntry(fileName))
                                zip.getInputStream(entry).use { input -> input.copyTo(bclOut) }
                                bclOut.closeEntry()
                                dllCount++
                            }
                        }
                    }
                }
            }

            require(File(abiJniDir, "libcoreclr.so").isFile) {
                "Expected libcoreclr.so in $pkgId $version ($abi), found $nativeCount native libs"
            }
            require(dllCount > 0) {
                "Expected managed BCL assemblies in $pkgId $version ($abi)"
            }

            val abiManifest = Properties().apply {
                setProperty("abi", abi)
                setProperty("rid", rid)
                setProperty("version", version)
                setProperty("nativeCount", nativeCount.toString())
                setProperty("dllCount", dllCount.toString())
            }
            File(abiAssetDir, "manifest.properties").outputStream().use {
                abiManifest.store(it, null)
            }
            runtimeInfo.setProperty("version.$abi", version)
            logger.lifecycle("Staged CoreCLR $version ($abi): $nativeCount native .so, $dllCount BCL .dll")
        }

        File(coreClrAssetsDir, "runtime-info.properties").outputStream().use {
            runtimeInfo.store(it, null)
        }
    }
}

val syncWorkshopBridge by tasks.registering {
    group = "coreclr"
    description = "Packages compiled SteamKit2 Workshop bridge assemblies into assets/workshop/workshop.zip."

    val publishDir = rootProject.file("workshop-bridge/publish")
    val outAssetsDir = generatedWorkshopAssetsDir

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
    task.name.startsWith("merge") &&
        (task.name.endsWith("JniLibFolders") || task.name.endsWith("Assets")) &&
        !task.name.contains("UnitTest")
}.configureEach {
    dependsOn(syncCoreClrRuntime, syncWorkshopBridge)
}

dependencies {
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
