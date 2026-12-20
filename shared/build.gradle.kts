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
        description = "Downloads and unpacks the Mono runtime pack $monoPackVersion for $rid."
        val outDir = monoPackDir(rid)
        val marker = File(outDir, ".complete-$monoPackVersion")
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

    listOf(iosArm64(), iosSimulatorArm64()).forEach { target: KotlinNativeTarget ->
        val rid = monoRids.getValue(target.name)
        val nativeDir = monoNativeDir(rid)
        target.compilations.getByName("main").cinterops.create("mono") {
            definitionFile.set(project.file("src/nativeInterop/cinterop/mono.def"))
            includeDirs(File(nativeDir, "include/mono-2.0"))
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
