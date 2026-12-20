package com.tml.pockethoster.security

import com.tml.pockethoster.data.ModRepository
import com.tml.pockethoster.data.ServerRepository
import com.tml.pockethoster.domain.FrpRelayPreset
import com.tml.pockethoster.domain.PublicIpConfig
import com.tml.pockethoster.domain.ServerConfig
import com.tml.pockethoster.domain.ServerDraft
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.domain.TmodFixture
import com.tml.pockethoster.domain.WorldDifficulty
import com.tml.pockethoster.domain.WorldSize
import com.tml.pockethoster.domain.WorldSettings
import com.tml.pockethoster.linux.FrpLinuxLaunch
import com.tml.pockethoster.runtime.WorkshopContentInstaller
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Properties
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SecurityHardeningTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun workshopZipExtractionBlocksZipSlipAndSizeAndEntryBombs() {
        // 1. Zip Slip path traversal
        val slipZip = File(tempFolder.root, "slip.zip")
        ZipOutputStream(FileOutputStream(slipZip)).use { zos ->
            zos.putNextEntry(ZipEntry("../escaped.txt"))
            zos.write("pwned".toByteArray())
            zos.closeEntry()
        }
        val dest1 = tempFolder.newFolder("dest1")
        try {
            WorkshopContentInstaller.extractZipSafely(slipZip, dest1)
            fail("Expected Zip Slip to be blocked")
        } catch (expected: IOException) {
            assertTrue(expected.message.orEmpty().contains("unsafe path", ignoreCase = true))
        }

        // 2. Uncompressed size bomb (small limit for fast test)
        val sizeBombZip = File(tempFolder.root, "size-bomb.zip")
        ZipOutputStream(FileOutputStream(sizeBombZip)).use { zos ->
            zos.putNextEntry(ZipEntry("big.bin"))
            zos.write(ByteArray(10_000) { 0x41 })
            zos.closeEntry()
        }
        val dest2 = tempFolder.newFolder("dest2")
        try {
            WorkshopContentInstaller.extractZipSafely(sizeBombZip, dest2, maxEntries = 100, maxTotalBytes = 4_096L)
            fail("Expected uncompressed size bomb to be blocked")
        } catch (expected: IOException) {
            assertTrue(expected.message.orEmpty().contains("size limit", ignoreCase = true))
        }

        // 3. Entry count bomb
        val entryBombZip = File(tempFolder.root, "entry-bomb.zip")
        ZipOutputStream(FileOutputStream(entryBombZip)).use { zos ->
            repeat(12) { idx ->
                zos.putNextEntry(ZipEntry("file_$idx.txt"))
                zos.write("ok".toByteArray())
                zos.closeEntry()
            }
        }
        val dest3 = tempFolder.newFolder("dest3")
        try {
            WorkshopContentInstaller.extractZipSafely(entryBombZip, dest3, maxEntries = 5, maxTotalBytes = 1024 * 1024L)
            fail("Expected entry count bomb to be blocked")
        } catch (expected: IOException) {
            assertTrue(expected.message.orEmpty().contains("entry limit", ignoreCase = true))
        }
    }

    @Test
    fun frpTomlEnablesTlsAndBlocksNewlineInjection() {
        val server = ServerConfig(
            id = "sec-test-1",
            name = "Secure",
            software = ServerSoftware.TMODLOADER,
            version = "1.4.4",
            world = WorldSettings("World", WorldSize.SMALL, WorldDifficulty.NORMAL, "", 8, 7777),
            createdAt = 1L,
            publicIp = PublicIpConfig(
                enabled = true,
                preset = FrpRelayPreset.CUSTOM,
                serverAddr = "relay.example.com\n[[proxies]]",
                serverPort = 7000,
                authToken = "tok\"en\r\nadmin = true",
                remotePort = 32145,
            ),
        )
        val toml = FrpLinuxLaunch.buildConfigToml(server)
        val lines = toml.lines().map { it.trim() }
        assertTrue("transport.tls.enable = true" in lines)
        // Newlines were stripped and quotes escaped, so neither injected key nor extra table header exists
        assertTrue(lines.none { it.startsWith("admin") })
        assertEquals(1, lines.count { it == "[[proxies]]" })
        assertTrue(lines.any { it.startsWith("auth.token = \"tok\\\"en") })
    }

    @Test
    fun serverRepositoryRevalidatesTamperedPublicIpFieldsOnLoad() {
        val filesDir = tempFolder.newFolder("repo-files")
        val repo = ServerRepository(filesDir)
        val created = repo.createServer(
            ServerDraft(
                name = "PublicTest",
                software = ServerSoftware.TMODLOADER,
                worldName = "SafeWorld",
                port = 32111,
                publicIp = PublicIpConfig(enabled = true, preset = FrpRelayPreset.FREEFRP_NET, remotePort = 32111),
            ),
        )
        // Tamper with server.properties directly on disk to inject quotes/newlines
        val propsFile = File(filesDir, "profiles/${created.id}/server.properties")
        val props = Properties().apply { propsFile.inputStream().use(::load) }
        props.setProperty("publicIpAddr", "evil.host\"\nfoo=bar")
        props.setProperty("publicIpToken", "bad\ntoken")
        propsFile.outputStream().use { props.store(it, null) }

        val reloaded = ServerRepository(filesDir).loadServer(created.id)!!
        assertEquals(FrpRelayPreset.FREEFRP_NET.serverAddr, reloaded.publicIp.serverAddr)
        assertEquals(FrpRelayPreset.FREEFRP_NET.authToken, reloaded.publicIp.authToken)
    }

    @Test
    fun localModImportRejectsCorruptedOrTamperedSha1Payload() {
        val sourceDir = tempFolder.newFolder("tmod-src")
        val modsDir = tempFolder.newFolder("tmod-dest")
        val validFile = TmodFixture.write(sourceDir, name = "IntegrityMod", version = "1.0.0")

        // Flip a byte inside the payload after the 20-byte SHA-1 + 256-byte signature
        val tamperedBytes = validFile.readBytes()
        tamperedBytes[tamperedBytes.lastIndex] = (tamperedBytes.last().toInt() xor 0xFF).toByte()

        val repo = ModRepository(modsDir)
        try {
            tamperedBytes.inputStream().use { stream ->
                repo.importModStream(stream, "IntegrityMod.tmod")
            }
            fail("Expected tampered .tmod import to fail SHA-1 check")
        } catch (expected: IOException) {
            assertTrue(
                expected.message.orEmpty().contains("SHA-1", ignoreCase = true) ||
                    expected.message.orEmpty().contains("Invalid .tmod", ignoreCase = true),
            )
        }
    }
}
