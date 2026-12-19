package com.tml.pockethoster.linux

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DpkgStatusTest {
    private val status = """
        |Package: libicu76
        |Status: install ok installed
        |Priority: optional
        |Installed-Size: 37220
        |Architecture: arm64
        |Version: 76.1-4
        |Description: International Components for Unicode
        | ICU is a C++ and C library that provides robust and full-featured
        | Unicode and locale support.
        |
        |Package: tzdata
        |Status: install ok installed
        |Architecture: all
        |Version: 2025b-4
        |
        |Package: mono-runtime
        |Status: install ok half-configured
        |Architecture: arm64
        |Version: 6.12.0.199+dfsg-6
        |
        |Package: libssl3t64
        |Status: install reinstreq half-installed
        |Architecture: arm64
        |
        |Package: removed-thing
        |Status: deinstall ok config-files
        |Architecture: arm64
        |
        |Package: zlib1g
        |Status: install ok not-installed
        |Architecture: amd64
        |
        |Package: zlib1g
        |Status: install ok installed
        |Architecture: arm64
        |Version: 1:1.3.dfsg+really1.3.1-1+b1
        |
        |Package: broken
        |Status: install ok
        |""".trimMargin()

    private val db = DpkgDatabase.parse(status)

    @Test
    fun readsInstalledPackages() {
        assertTrue(db.isInstalled("libicu76"))
        assertEquals("76.1-4", db.get("libicu76")!!.version)
        assertEquals(37220L, db.get("libicu76")!!.installedSizeKib)
        assertEquals("all", db.get("tzdata")!!.architecture)
        assertTrue(db.isInstalled("tzdata"))
    }

    @Test
    fun archQualifiedNamesResolve() {
        assertTrue(db.isInstalled("libicu76:arm64"))
    }

    @Test
    fun multiarchPrefersInstalledCopy() {
        assertEquals("arm64", db.get("zlib1g")!!.architecture)
        assertTrue(db.isInstalled("zlib1g"))
    }

    @Test
    fun configFilesAndMissingAreNotInstalled() {
        assertFalse(db.isInstalled("removed-thing"))
        assertFalse(db.isInstalled("nope"))
        assertNull(db.get("broken"))
    }

    @Test
    fun interruptedPackagesAreDetected() {
        assertEquals(setOf("mono-runtime", "libssl3t64"), db.interrupted.map { it.name }.toSet())
        assertFalse(db.isInstalled("mono-runtime"))
    }

    @Test
    fun continuationLinesAreFolded() {
        val fields = DpkgDatabase.parseStanza("Package: a\nDescription: first\n second line\n")
        assertEquals("first\nsecond line", fields["Description"])
    }

    @Test
    fun architectureCountsCountInstalledOnly() {
        assertEquals(mapOf("arm64" to 2, "all" to 1), db.architectureCounts)
    }

    @Test
    fun readsFromRootfsAndDetectsPendingUpdates() {
        val root = kotlin.io.path.createTempDirectory("rootfs").toFile()
        assertTrue(DpkgDatabase.read(root).packages.isEmpty())
        DpkgDatabase.statusFile(root).apply { parentFile.mkdirs(); writeText(status) }
        assertTrue(DpkgDatabase.read(root).isInstalled("libicu76"))
        assertFalse(DpkgDatabase.hasPendingUpdates(root))
        DpkgDatabase.updatesDir(root).mkdirs()
        java.io.File(DpkgDatabase.updatesDir(root), "tmp.i").writeText("")
        assertFalse(DpkgDatabase.hasPendingUpdates(root))
        java.io.File(DpkgDatabase.updatesDir(root), "0001").writeText("x")
        assertTrue(DpkgDatabase.hasPendingUpdates(root))
        root.deleteRecursively()
    }
}
