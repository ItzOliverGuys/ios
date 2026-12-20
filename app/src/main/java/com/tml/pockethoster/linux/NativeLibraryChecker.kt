package com.tml.pockethoster.linux

import java.io.File

enum class DependencyLookup(val label: String) {
    FOUND("found"),
    MISSING("missing"),
    WRONG_ARCH("wrong architecture"),
}

/** One DT_NEEDED entry of a library and where (if anywhere) it was found. */
data class NeededLibrary(
    val name: String,
    val lookup: DependencyLookup,
    /** Guest path or app-relative path of the match, when found. */
    val foundAt: String?,
    val machine: ElfMachine?,
)

enum class NativeLibStatus(val label: String) {
    OK("Compatible"),
    MISSING_DEPENDENCY("Missing dependency"),
    WRONG_ARCH("Wrong architecture"),
    /** Not usable on ARM64, but only an optional feature depends on it. */
    OPTIONAL_LIMITATION("Optional, unavailable"),
    UNREADABLE("Not a readable ELF file"),
}

data class NativeLibraryResult(
    /** Path relative to the scanned install, e.g. Libraries/Native/Linux-arm64/libFNA3D.so.0. */
    val path: String,
    val machine: ElfMachine?,
    val elfClass: String?,
    val needed: List<NeededLibrary>,
    val status: NativeLibStatus,
    val optional: Boolean,
    val note: String?,
)

data class NativeCheckReport(val libraries: List<NativeLibraryResult>, val checkedAtMillis: Long) {
    val requiredProblems: List<NativeLibraryResult>
        get() = libraries.filter { !it.optional && it.status != NativeLibStatus.OK }
    val optionalLimitations: List<NativeLibraryResult>
        get() = libraries.filter { it.optional && it.status != NativeLibStatus.OK }
    val ok: Boolean get() = requiredProblems.isEmpty()

    fun missingDependencies(): List<String> =
        requiredProblems.flatMap { lib -> lib.needed.filter { it.lookup == DependencyLookup.MISSING }.map { it.name } }.distinct()
}

/** Which files of an install are optional, and why; everything else is required. */
fun interface OptionalRule {
    fun reason(relativePath: String): String?
}

/**
 * Checks native libraries of an installed server or runtime without loading them: each ELF is
 * read with [ElfReader] (architecture, class, DT_NEEDED) and every needed library is looked up
 * in the same folder, the given app folders, and the distribution's library folders. A missing
 * library and one built for another CPU are reported separately. Nothing is executed, loaded or
 * dlopen()ed, so an incompatible file (e.g. x86-64 libsteam_api.so) is safe to inspect.
 */
class NativeLibraryChecker(
    private val guest: GuestFs?,
    private val clock: () -> Long = System::currentTimeMillis,
    private val targetArch: GuestArch = GuestArch.ARM64,
) {
    fun check(
        root: File,
        files: List<File>,
        /** Extra host folders searched for needed libraries (e.g. the other native folders). */
        searchDirs: List<File> = emptyList(),
        optional: OptionalRule = OptionalRule { null },
    ): NativeCheckReport {
        val results = files.sortedBy { it.path }.map { file ->
            val rel = file.relativeToOrNull(root)?.invariantSeparatorsPath ?: file.name
            val optionalReason = optional.reason(rel)
            val elf = runCatching { ElfReader.read(file) }.getOrNull()
                ?: return@map NativeLibraryResult(rel, null, null, emptyList(), NativeLibStatus.UNREADABLE, optionalReason != null, optionalReason)
            if (!elf.matches(targetArch)) {
                return@map NativeLibraryResult(
                    rel, elf.machine, elf.classLabel, emptyList(),
                    if (optionalReason != null) NativeLibStatus.OPTIONAL_LIMITATION else NativeLibStatus.WRONG_ARCH,
                    optionalReason != null,
                    optionalReason ?: "Built for ${elf.machine.label}; this device runs ${targetArch.archLabel} code only",
                )
            }
            val dirs = listOf(file.parentFile!!) + searchDirs
            val needed = elf.needed.map { lookup(it, dirs) }
            val status = when {
                needed.any { it.lookup == DependencyLookup.WRONG_ARCH } -> NativeLibStatus.WRONG_ARCH
                needed.any { it.lookup == DependencyLookup.MISSING } -> NativeLibStatus.MISSING_DEPENDENCY
                else -> NativeLibStatus.OK
            }
            val finalStatus = if (status != NativeLibStatus.OK && optionalReason != null) NativeLibStatus.OPTIONAL_LIMITATION else status
            NativeLibraryResult(rel, elf.machine, elf.classLabel, needed, finalStatus, optionalReason != null, optionalReason)
        }
        return NativeCheckReport(results, clock())
    }

    private fun lookup(name: String, hostDirs: List<File>): NeededLibrary {
        for (dir in hostDirs) {
            val f = File(dir, name)
            if (f.isFile) return classify(name, f, "app:${dir.name}/$name")
        }
        val g = guest ?: return NeededLibrary(name, DependencyLookup.MISSING, null, null)
        val hit = g.findIn(targetArch.libraryDirs, name) ?: return NeededLibrary(name, DependencyLookup.MISSING, null, null)
        return classify(name, hit.second, hit.first)
    }

    private fun classify(name: String, file: File, where: String): NeededLibrary {
        val elf = runCatching { ElfReader.read(file) }.getOrNull()
        return when {
            elf == null -> NeededLibrary(name, DependencyLookup.FOUND, where, null) // e.g. a linker script
            elf.matches(targetArch) -> NeededLibrary(name, DependencyLookup.FOUND, where, elf.machine)
            else -> NeededLibrary(name, DependencyLookup.WRONG_ARCH, where, elf.machine)
        }
    }

    companion object {
        /** Regular files that start with the ELF magic, below [dir], not following links. */
        fun elfFiles(dir: File, maxDepth: Int = 8): List<File> {
            if (!dir.isDirectory) return emptyList()
            return dir.walkTopDown().maxDepth(maxDepth)
                .filter { java.nio.file.Files.isRegularFile(it.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS) }
                .filter { ElfReader.isElf(it) }
                .toList()
        }
    }
}

/** What to scan in a tModLoader install, and which files are optional. */
object TModLoaderNatives {
    const val ARM64_DIR = "Libraries/Native/Linux-arm64"

    const val STEAM_NOTE =
        "Steamworks (libsteam_api.so) ships for x86-64 only, so Steam features are unavailable. It is never loaded; " +
            "a dedicated server can run without Steam (unverified on this device)."

    const val FILE_DIALOG_NOTE =
        "Native file dialog (libnfd) is used by the game client only, not by a dedicated server (assumption, unverified)."

    const val CLIENT_MEDIA_NOTE =
        "Graphics, audio and video library of the game client (FNA). A dedicated server is not expected to load it, " +
            "but that is unverified until a server run on this device. tModLoader's Linux-arm64 folder ships SDL2 as " +
            "libSDL2-2.0.so while libFNA3D and libFAudio ask for libSDL2-2.0.so.0; the distribution package libsdl2-2.0-0 " +
            "would provide that name."

    private val CLIENT_MEDIA = listOf("libFNA3D", "libFAudio", "libSDL2", "libtheorafile")

    val optional = OptionalRule { rel ->
        val name = rel.substringAfterLast('/')
        when {
            name == "libsteam_api.so" -> STEAM_NOTE
            name.startsWith("libnfd") -> FILE_DIALOG_NOTE
            CLIENT_MEDIA.any { name.startsWith(it) } -> CLIENT_MEDIA_NOTE
            else -> null
        }
    }

    /** The architecture's natives plus every libsteam_api.so (to report the Steam limitation). */
    fun filesToCheck(installDir: File, targetArch: GuestArch = GuestArch.ARM64): List<File> {
        val archNatives = if (targetArch == GuestArch.ARM64) {
            NativeLibraryChecker.elfFiles(File(installDir, ARM64_DIR), maxDepth = 1)
        } else {
            emptyList()
        }
        val steam = File(installDir, "Libraries").takeIf { it.isDirectory }?.walkTopDown()
            ?.filter { it.isFile && it.name == "libsteam_api.so" }?.toList().orEmpty()
        return (archNatives + steam).distinct()
    }

    fun hasArm64Natives(installDir: File): Boolean = File(installDir, ARM64_DIR).isDirectory
}

/** The native parts of a shared .NET runtime folder (the dotnet host, hostfxr and the runtime). */
object DotnetNatives {
    fun filesToCheck(runtimeDir: File): List<File> {
        val host = File(runtimeDir, "dotnet").takeIf { it.isFile }?.let { listOf(it) }.orEmpty()
        val fxr = NativeLibraryChecker.elfFiles(File(runtimeDir, "host"), maxDepth = 3)
        val shared = NativeLibraryChecker.elfFiles(File(runtimeDir, "shared"), maxDepth = 3)
        return host + fxr + shared
    }

    const val LTTNG_NOTE =
        "LTTng tracing provider. CoreCLR loads it only when liblttng-ust is present; .NET runs without it."

    val optional = OptionalRule { rel -> if (rel.endsWith("libcoreclrtraceptprovider.so")) LTTNG_NOTE else null }

    /** Runtime libraries also look each other up in their own folder. */
    fun searchDirs(runtimeDir: File): List<File> =
        File(runtimeDir, "shared/Microsoft.NETCore.App").listFiles()?.filter { it.isDirectory }.orEmpty()
}
