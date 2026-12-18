package com.tml.pockethoster.install

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.util.Properties

/**
 * Where installations live inside private app storage:
 *
 * ```
 * filesDir/
 * ├── linux/distros/{debian-13,ubuntu-24.04}/   one root filesystem per distribution
 * ├── runtimes/dotnet/<version>/                 shared .NET runtimes, usable by either distro
 * ├── software/{terraria,tmodloader}/<version>/  server software
 * ├── downloads/temporary/                       .part files and extraction staging
 * └── installations/{jobs,manifests}/            job state and install manifests
 * ```
 *
 * Nothing here ever resolves into `profiles/` or `servers/`; [requireRemovable] enforces it.
 */
class InstallLayout(val filesDir: File) {
    val temporaryDir: File get() = File(filesDir, "downloads/temporary")
    val jobsDir: File get() = File(filesDir, "installations/jobs")
    val manifestsDir: File get() = File(filesDir, "installations/manifests")

    fun installDir(component: ComponentId, version: String): File =
        File(filesDir, relativeInstallPath(component, version))

    fun relativeInstallPath(component: ComponentId, version: String): String =
        if (component.versioned) "${component.relativeRoot}/${safeSegment(version)}" else component.relativeRoot

    fun partFile(jobId: String): File = File(temporaryDir, "${safeSegment(jobId)}.part")

    fun stagingDir(jobId: String): File = File(temporaryDir, "${safeSegment(jobId)}.stage")

    /** Where an install being replaced waits until the new one is in place. */
    fun replacedDir(component: ComponentId, version: String, jobId: String): File {
        val target = installDir(component, version)
        return File(target.parentFile, ".${target.name}.replaced-${safeSegment(jobId)}")
    }

    fun manifestFile(installKey: String): File = File(manifestsDir, "${safeSegment(installKey)}.properties")

    /** "App storage › linux/distros/debian-13" — never an absolute path. */
    fun locationLabel(component: ComponentId, version: String): String =
        "App storage › ${relativeInstallPath(component, version)}"

    /**
     * Returns [dir] if it is an install folder this layout owns and may delete. Anything else —
     * filesDir itself, profiles/, servers/, a component root, a path with links or `..` —
     * throws, so a bug elsewhere can never turn a removal into a deletion of user data.
     */
    fun requireRemovable(dir: File): File {
        val base = filesDir.canonicalFile
        val canonical = dir.canonicalFile
        if (Files.isSymbolicLink(dir.toPath())) throw IOException("Install folder is a link")
        val relative = canonical.relativeToOrNull(base)?.invariantSeparatorsPath
            ?: throw IOException("Install folder is outside app storage")
        val first = relative.substringBefore('/')
        if (first == PROFILES || first == SERVERS || relative.isEmpty()) {
            throw IOException("Refusing to touch $first")
        }
        val owner = ComponentId.entries.firstOrNull { relative.startsWith(it.relativeRoot) }
            ?: throw IOException("Not an install folder")
        val ok = if (owner.versioned) {
            val rest = relative.removePrefix(owner.relativeRoot)
            rest.startsWith("/") && rest.count { it == '/' } == 1 && rest.length > 1
        } else {
            relative == owner.relativeRoot
        }
        if (!ok) throw IOException("Not an install folder")
        return canonical
    }

    companion object {
        const val PROFILES = "profiles"
        const val SERVERS = "servers"

        /** Versions and ids become folder names; anything unusual is replaced, never trusted. */
        fun safeSegment(value: String): String {
            val cleaned = value.map { if (it.isLetterOrDigit() || it == '.' || it == '-' || it == '_' || it == '@' || it == '+') it else '_' }
                .joinToString("")
            require(cleaned.isNotEmpty() && cleaned != "." && cleaned != ".." && cleaned.length <= 120) { "Invalid name" }
            return cleaned
        }
    }
}

internal object PropertiesFiles {
    fun read(file: File): Properties? {
        if (!file.isFile) return null
        return runCatching {
            Properties().apply { file.inputStream().use { load(it) } }
        }.getOrNull()
    }

    /** Writes to a sibling temp file, syncs it and renames it over [file]. */
    fun writeAtomically(file: File, properties: Properties) {
        val parent = file.parentFile ?: throw IOException("No parent folder")
        if (!parent.isDirectory && !parent.mkdirs()) throw IOException("Could not create ${parent.name}")
        val temp = File(parent, ".${file.name}.tmp")
        temp.outputStream().use { out ->
            properties.store(out, null)
            out.fd.sync()
        }
        try {
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (e: IOException) {
            temp.delete()
            throw e
        }
    }
}

object FileTreeOps {
    /** Total bytes of regular files under [root]; links are counted as themselves, never followed. */
    fun sizeOf(root: File): Long {
        if (!Files.exists(root.toPath(), LinkOption.NOFOLLOW_LINKS)) return 0
        if (Files.isSymbolicLink(root.toPath())) return 0
        if (root.isFile) return root.length()
        return root.listFiles()?.sumOf { sizeOf(it) } ?: 0
    }

    /**
     * Deletes [root] recursively without following symbolic links. Folders are made writable
     * first, since root filesystems contain read-only folders.
     */
    fun deleteRecursively(root: File): Boolean {
        val path = root.toPath()
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return true
        if (!Files.isSymbolicLink(path) && Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
            root.setWritable(true, true)
            root.setExecutable(true, true)
            root.setReadable(true, true)
            root.listFiles()?.forEach { deleteRecursively(it) }
        }
        return try {
            Files.deleteIfExists(path)
            true
        } catch (_: IOException) {
            false
        }
    }
}
