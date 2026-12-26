import java.io.File
import java.net.URI
import java.util.zip.ZipFile
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget

plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("com.android.library")
}

// ---------------------------------------------------------------------------------------------
// Mono runtime pack for the iOS Darwin engine.
//
// The pack (NuGet Microsoft.NETCore.App.Runtime.Mono.<rid>) is downloaded from nuget.org at build
// time, on macOS only, into build/mono-runtime/<rid>/. It is never committed. It provides the
// Mono embedding headers (cinterop), libmonosgen-2.0 and the System.*.Native libraries the app
// links/embeds, and the base class library assemblies the app copies into its bundle.
// ---------------------------------------------------------------------------------------------
val monoPackVersion = (findProperty("monoRuntimePackVersion") as String?) ?: "10.0.16"

/** Kotlin/Native target name → .NET runtime identifier of its Mono runtime pack. */
val monoRids = mapOf(
    "iosArm64" to "ios-arm64",
    "iosSimulatorArm64" to "iossimulator-arm64",
)

fun monoPackDir(rid: String): File = layout.buildDirectory.dir("mono-runtime/$rid").get().asFile
fun monoNativeDir(rid: String): File = File(monoPackDir(rid), "runtimes/$rid/native")

monoRids.forEach { (targetName, rid) ->
    val taskName = "downloadMonoRuntime" + targetName.replaceFirstChar { it.uppercase() }
    tasks.register(taskName) {
        group = "mono"
        description = "Downloads and unpacks the Mono runtime pack $monoPackVersion for $rid, and its AOT cross compiler."
        val outDir = monoPackDir(rid)
        // v2: the pack folder also holds aot-cross/ (see below), so older unpacks are refreshed.
        // The AOT cross compiler is a macOS program: take the build for this Mac's CPU, so Intel
        // runners (macos-*-intel) can compile CoreLib too. v3: the marker records that CPU.
        val hostArch = if (System.getProperty("os.arch").orEmpty().lowercase() in setOf("aarch64", "arm64")) "osx-arm64" else "osx-x64"
        val marker = File(outDir, ".complete-v3-$monoPackVersion-$hostArch")
        inputs.property("hostArch", hostArch)
        inputs.property("version", monoPackVersion)
        outputs.dir(outDir)
        onlyIf { !marker.isFile }
        doLast {
            val id = "microsoft.netcore.app.runtime.mono.$rid"
            val url = "https://api.nuget.org/v3-flatcontainer/$id/$monoPackVersion/$id.$monoPackVersion.nupkg"
            outDir.deleteRecursively()
            outDir.mkdirs()
            val nupkg = File(outDir, "pack.nupkg")
            logger.lifecycle("Downloading $url")
            URI(url).toURL().openStream().use { input -> nupkg.outputStream().use { input.copyTo(it) } }
            ZipFile(nupkg).use { zip ->
                zip.entries().asSequence().filter { !it.isDirectory && it.name.startsWith("runtimes/") }.forEach { entry ->
                    val target = File(outDir, entry.name)
                    require(target.canonicalPath.startsWith(outDir.canonicalPath)) { "Bad entry ${entry.name}" }
                    target.parentFile.mkdirs()
                    zip.getInputStream(entry).use { input -> target.outputStream().use { input.copyTo(it) } }
                }
            }
            nupkg.delete()
            require(File(monoNativeDir(rid), "libmonosgen-2.0.dylib").isFile) { "libmonosgen-2.0.dylib missing from $id" }

            // The Mono AOT cross compiler of the same version, built for this Mac's CPU (same runtime build, so its AOT images
            // match this libmonosgen). Apple silicon forbids writable+executable memory to this
            // runtime on the simulator and on devices, so the interpreter needs
            // System.Private.CoreLib AOT-compiled with --aot=interp (it holds the interpreter's
            // trampolines); iosApp/embed-dotnet-runtime.sh compiles it at app build time.
            val crossId = "microsoft.netcore.app.runtime.aot.$hostArch.cross.$rid"
            val crossUrl = "https://api.nuget.org/v3-flatcontainer/$crossId/$monoPackVersion/$crossId.$monoPackVersion.nupkg"
            val crossDir = File(outDir, "aot-cross")
            val crossPkg = File(outDir, "cross.nupkg")
            logger.lifecycle("Downloading $crossUrl")
            URI(crossUrl).toURL().openStream().use { input -> crossPkg.outputStream().use { input.copyTo(it) } }
            ZipFile(crossPkg).use { zip ->
                // Only the compiler itself: llc/opt are for LLVM mode, which is not used.
                zip.getEntry("tools/mono-aot-cross")?.let { entry ->
                    val target = File(crossDir, "tools/mono-aot-cross")
                    target.parentFile.mkdirs()
                    zip.getInputStream(entry).use { input -> target.outputStream().use { input.copyTo(it) } }
                    target.setExecutable(true)
                }
            }
            crossPkg.delete()
            require(File(crossDir, "tools/mono-aot-cross").isFile) { "tools/mono-aot-cross missing from $crossId" }
            marker.writeText(monoPackVersion)
        }
    }
}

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

    listOf(iosArm64(), iosSimulatorArm64()).forEach { target: KotlinNativeTarget ->
        val rid = monoRids.getValue(target.name)
        val nativeDir = monoNativeDir(rid)
        target.compilations.getByName("main").cinterops.create("mono") {
            definitionFile.set(project.file("src/nativeInterop/cinterop/mono.def"))
            includeDirs(File(nativeDir, "include/mono-2.0"))
        }
        // The in-app frpc library (native/frpc-ios) is looked up at run time with dlsym, so this binding
        // needs no library to build; the app links the library when CI built it (composeApp/build.gradle.kts).
        target.compilations.getByName("main").cinterops.create("frpc") {
            definitionFile.set(project.file("src/nativeInterop/cinterop/frpc.def"))
        }
        target.binaries.all {
            // libmonosgen-2.0.dylib (@rpath) is embedded in the app's Frameworks folder by the iosApp
            // build phase; the app's own rpath (@executable_path/Frameworks) finds it there.
            linkerOpts("-L${nativeDir.absolutePath}", "-lmonosgen-2.0")
        }
        target.binaries.framework {
            baseName = "Shared"
            isStatic = false
        }
    }

    sourceSets {
        commonMain.dependencies {
            // 1.9.0 is what the Android app's Compose already resolves, so Android is not bumped.
            api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0")
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}

monoRids.keys.forEach { targetName ->
    val cap = targetName.replaceFirstChar { it.uppercase() }
    tasks.matching {
        it.name == "cinteropMono$cap" || (it.name.startsWith("link") && it.name.endsWith(cap))
    }.configureEach {
        dependsOn("downloadMonoRuntime$cap")
    }
}

// Simulator test executables load libmonosgen-2.0.dylib straight from the downloaded pack.
tasks.withType<org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeSimulatorTest>().configureEach {
    environment("SIMCTL_CHILD_DYLD_LIBRARY_PATH", monoNativeDir("iossimulator-arm64").absolutePath)
}

android {
    namespace = "com.tml.pockethoster.shared"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
