package com.tml.pockethoster.data

import java.io.File
import java.nio.file.Files

/** File-tree helpers shared by the private storage code. None of them follow symbolic links. */
internal object FileTrees {
    fun isSymlink(file: File): Boolean = Files.isSymbolicLink(file.toPath())

    /**
     * Deletes [file] and, for a real directory, everything inside it. A symbolic link is removed
     * itself and never followed, so a link inside a server folder cannot make a delete reach
     * files elsewhere. Returns true when nothing is left at [file]'s path.
     */
    fun deleteSafely(file: File): Boolean {
        if (isSymlink(file)) return file.delete()
        if (!file.exists()) return true
        if (file.isDirectory) {
            file.listFiles()?.forEach { child ->
                if (!deleteSafely(child)) return false
            }
        }
        return file.delete() || !file.exists()
    }
}
