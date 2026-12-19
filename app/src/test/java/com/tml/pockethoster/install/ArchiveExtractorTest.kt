package com.tml.pockethoster.install

import com.tml.pockethoster.install.Fixtures.TarItem
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ArchiveExtractorTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val extractor = ArchiveExtractor(JvmFileSystemOps)

    private fun archive(bytes: ByteArray, name: String = "a.bin"): File = temp.newFile(name).apply { writeBytes(bytes) }

    @Test
    fun extractsRootfsWithLinksAndExecBits() {
        val dest = temp.newFolder("out")
        val result = extractor.extract(archive(Fixtures.rootfs()), ArchiveFormat.TAR_GZ, dest)
        assertEquals("13.8\n", File(dest, "etc/debian_version").readText())
        val tool = File(dest, "usr/bin/tool")
        assertTrue(PosixFilePermission.OWNER_EXECUTE in Files.getPosixFilePermissions(tool.toPath()))
        assertTrue(PosixFilePermission.OTHERS_EXECUTE in Files.getPosixFilePermissions(tool.toPath()))
        val bin = File(dest, "bin").toPath()
        assertTrue(Files.isSymbolicLink(bin))
        assertEquals("usr/bin", Files.readSymbolicLink(bin).toString())
        val link = File(dest, "usr/bin/tool-link")
        assertEquals(tool.readText(), link.readText())
        assertEquals(Files.getAttribute(tool.toPath(), "unix:ino"), Files.getAttribute(link.toPath(), "unix:ino"))
        assertEquals(1, result.symlinks)
        assertEquals(1, result.hardlinks)
        assertEquals(2, result.files)
    }

    @Test
    fun refusedHardLinkBecomesIdenticalCopy() {
        val noLinks = object : FileSystemOps by JvmFileSystemOps {
            override fun hardlink(existing: File, link: File) = throw IOException("EACCES (link refused)")
        }
        val dest = temp.newFolder("out")
        val result = ArchiveExtractor(noLinks).extract(archive(Fixtures.rootfs()), ArchiveFormat.TAR_GZ, dest)
        assertEquals(1, result.hardlinks)
        assertEquals(1, result.hardlinksCopied)
        val tool = File(dest, "usr/bin/tool").toPath()
        val copy = File(dest, "usr/bin/tool-link").toPath()
        assertEquals(tool.toFile().readText(), copy.toFile().readText())
        assertEquals(Files.getPosixFilePermissions(tool), Files.getPosixFilePermissions(copy))
    }

    @Test
    fun absoluteSymlinkTargetsAreKeptButNeverFollowed() {
        val dest = temp.newFolder("out")
        val outside = temp.newFolder("outside")
        extractor.extract(
            archive(Fixtures.tarGz(TarItem.Symlink("etc-link", outside.absolutePath), TarItem.Symlink("abs", "/etc/passwd"))),
            ArchiveFormat.TAR_GZ, dest,
        )
        assertEquals("/etc/passwd", Files.readSymbolicLink(File(dest, "abs").toPath()).toString())
        assertEquals(0, outside.list()!!.size)
    }

    @Test
    fun rejectsParentTraversalInTar() {
        assertRejected(Fixtures.tarGz(TarItem.FileItem("../evil.txt", "x".toByteArray())), ArchiveFormat.TAR_GZ)
        assertRejected(Fixtures.tarGz(TarItem.FileItem("./a/../../evil.txt", "x".toByteArray())), ArchiveFormat.TAR_GZ)
    }

    @Test
    fun absolutePathsInTarNeverLeaveTheDestination() {
        val name = "evil-${System.nanoTime()}.txt"
        val dest = temp.newFolder("out")
        // The tar reader strips the leading slash; either way nothing may be written to /tmp.
        try {
            extractor.extract(archive(Fixtures.tarGz(TarItem.FileItem("/tmp/$name", "x".toByteArray()))), ArchiveFormat.TAR_GZ, dest)
            assertTrue(File(dest, "tmp/$name").isFile)
        } catch (_: UnsafeArchiveException) {
        }
        assertFalse(File("/tmp/$name").exists())
        try {
            extractor.normalize("/etc/passwd")
            fail("expected rejection")
        } catch (_: UnsafeArchiveException) {
        }
    }

    @Test
    fun rejectsWritingThroughSymlink() {
        val outside = temp.newFolder("victim")
        val bytes = Fixtures.tarGz(
            TarItem.Symlink("escape", outside.absolutePath),
            TarItem.FileItem("escape/owned.txt", "x".toByteArray()),
        )
        assertRejected(bytes, ArchiveFormat.TAR_GZ)
        assertFalse(File(outside, "owned.txt").exists())
    }

    @Test
    fun rejectsHardlinkToOutsideFile() {
        val secret = temp.newFile("secret").apply { writeText("secret") }
        assertRejected(Fixtures.tarGz(TarItem.Hardlink("copy", "../${secret.name}")), ArchiveFormat.TAR_GZ)
        assertRejected(Fixtures.tarGz(TarItem.Hardlink("copy", "missing")), ArchiveFormat.TAR_GZ)
    }

    @Test
    fun skipsDeviceNodes() {
        val dest = temp.newFolder("out")
        val result = extractor.extract(archive(Fixtures.tarGz(TarItem.Dir("dev/"), TarItem.CharDevice("dev/null"))), ArchiveFormat.TAR_GZ, dest)
        assertEquals(1, result.skippedSpecial)
        assertFalse(File(dest, "dev/null").exists())
    }

    @Test
    fun rejectsZipSlip() {
        assertRejected(Fixtures.zip("../../evil.txt" to "x".toByteArray()), ArchiveFormat.ZIP)
        assertRejected(Fixtures.zip("/abs.txt" to "x".toByteArray()), ArchiveFormat.ZIP)
        assertRejected(Fixtures.zip("..\\win.txt" to "x".toByteArray()), ArchiveFormat.ZIP)
    }

    @Test
    fun extractsZipKeepingModes() {
        val dest = temp.newFolder("out")
        val bytes = Fixtures.zip(
            "dir/" to null,
            "dir/run.sh" to "#!/bin/sh".toByteArray(),
            "tModLoader.runtimeconfig.json" to "{}".toByteArray(),
            modes = mapOf("dir/run.sh" to 0b111_101_101),
        )
        val result = extractor.extract(archive(bytes), ArchiveFormat.ZIP, dest)
        assertEquals(2, result.files)
        assertTrue(Files.isExecutable(File(dest, "dir/run.sh").toPath()))
        assertFalse(Files.isExecutable(File(dest, "tModLoader.runtimeconfig.json").toPath()))
    }

    @Test
    fun corruptArchiveFails() {
        val dest = temp.newFolder("out")
        val bytes = Fixtures.rootfs().copyOf(40)
        try {
            extractor.extract(archive(bytes), ArchiveFormat.TAR_GZ, dest)
            fail("expected failure")
        } catch (_: IOException) {
        }
    }

    @Test
    fun normalizesHarmlessPrefixes() {
        assertEquals(listOf("etc", "hosts"), extractor.normalize("./etc/hosts"))
        assertEquals(listOf("etc"), extractor.normalize("././etc/"))
        assertEquals(null, extractor.normalize("./"))
    }

    private fun assertRejected(bytes: ByteArray, format: ArchiveFormat) {
        val dest = temp.newFolder()
        try {
            extractor.extract(archive(bytes, "bad-${System.nanoTime()}"), format, dest)
            fail("expected the archive to be rejected")
        } catch (_: UnsafeArchiveException) {
        }
    }
}
