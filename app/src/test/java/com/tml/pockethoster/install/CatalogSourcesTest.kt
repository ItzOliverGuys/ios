package com.tml.pockethoster.install

import com.tml.pockethoster.linux.GuestArch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Parsers run against excerpts of the real upstream metadata formats (no network). */
class CatalogSourcesTest {
    private val server = TestServer()

    @After
    fun tearDown() = server.close()

    @Test
    fun debianArtifactComesFromPinnedCommitAndLayerDigest() {
        val branch = """{"name":"dist-arm64v8","commit":{"sha":"657d5664bd8e7d6833fa48225b8110774cc17666",
            "commit":{"message":"Update to 20261123 for arm64v8 (debuerreotype 0.17)"}}}"""
        val (sha, serial) = DebianSource.parseBranch(branch)
        assertEquals("657d5664bd8e7d6833fa48225b8110774cc17666", sha)
        assertEquals("20261123", serial)
        val manifest = """{"schemaVersion":2,"layers":[{"mediaType":"application/vnd.oci.image.layer.v1.tar+gzip",
            "digest":"sha256:48fb00926fe468d83ca04ee6775f36350d17e0f328dfcb03aadb5de0c52ae3f6","size":30198034}]}"""
        val base = "https://raw.githubusercontent.com/${DebianSource.REPO}/$sha/trixie/slim/"
        val artifact = DebianSource.buildArtifact(base, "13.8", "arm64", serial, manifest)
        assertEquals("13.8+20261123", artifact.version)
        assertEquals(base + "oci/blobs/rootfs.tar.gz", artifact.url)
        assertEquals(30198034L, artifact.sizeBytes)
        assertEquals(ChecksumAlgorithm.SHA256, artifact.checksum!!.algorithm)
        assertEquals("48fb00926fe468d83ca04ee6775f36350d17e0f328dfcb03aadb5de0c52ae3f6", artifact.checksum!!.hex)
        assertNull(artifact.notInstallableReason)
        assertNotNull(DebianSource.buildArtifact(base, "13.8", "amd64", serial, manifest).notInstallableReason)
    }

    @Test
    fun ubuntuSumsGiveArm64PointReleasesNewestFirst() {
        val sums = """
            6bc2cde3930ad088b3bb46fa45279e96d25bc3810f209850ecbe4722711874f9 *ubuntu-base-24.04.3-base-amd64.tar.gz
            7b2dced6dd56ad5e4a813fa25c8de307b655fdabc6ea9213175a92c48dabb048 *ubuntu-base-24.04.3-base-arm64.tar.gz
            a91d5a93010193712d346d761372b7c9db6dfcf093893161c64ca107f05914f2 *ubuntu-base-24.04.5-base-arm64.tar.gz
            04207713ece899c3740823d33690441ad3a7f0ded1101aca744e2b0f37ac7ff2 *ubuntu-base-24.04.4-base-arm64.tar.gz
            4fcee4d278f1c5232e085a021a85e4c6cef3853557a88d98ff380b5e5d5841bb *ubuntu-base-24.04.5-base-armhf.tar.gz
        """.trimIndent()
        val list = UbuntuSource.parseSums(sums)
        assertEquals(listOf("24.04.5", "24.04.4", "24.04.3"), list.map { it.version })
        assertEquals(UbuntuSource.BASE + "ubuntu-base-24.04.5-base-arm64.tar.gz", list.first().url)
        assertEquals("a91d5a93010193712d346d761372b7c9db6dfcf093893161c64ca107f05914f2", list.first().checksum!!.hex)
    }

    @Test
    fun dotnetChannelsAndLinuxArm64Runtime() {
        val index = """{"releases-index":[
            {"channel-version":"11.0","latest-runtime":"11.0.1","support-phase":"active","eol-date":"2028-11-14","releases.json":"https://x/11.0/releases.json"},
            {"channel-version":"10.0","latest-runtime":"10.0.16","support-phase":"active","eol-date":"2028-11-14","releases.json":"https://x/10.0/releases.json"},
            {"channel-version":"8.0","latest-runtime":"8.0.34","support-phase":"eol","eol-date":"2026-11-10","releases.json":"https://x/8.0/releases.json"}]}"""
        val channels = DotnetSource.parseIndex(index)
        // Only .NET 8.0 is offered; 10.0 and 11.0 in the index are ignored.
        assertEquals(listOf("8.0"), channels.map { it.version })
        val hash = "55a87aaf098481bc73082422a6bbbea0f796347076cfb74c8992685cb75d9a1d334313c9b013d726886086c22be11a234596edc43ecbb5057f585042acbc621d"
        val releases = """{"releases":[{"release-date":"2026-11-10","runtime":{"version":"8.0.34","files":[
            {"name":"dotnet-apphost-pack-linux-arm64.tar.gz","rid":"linux-arm64","url":"https://x/apphost.tar.gz","hash":"$hash"},
            {"name":"dotnet-runtime-linux-x64.tar.gz","rid":"linux-x64","url":"https://x/x64.tar.gz","hash":"$hash"},
            {"name":"dotnet-runtime-linux-arm64.zip","rid":"linux-arm64","url":"https://x/arm64.zip","hash":"$hash"},
            {"name":"dotnet-runtime-linux-arm64.tar.gz","rid":"linux-arm64","url":"https://x/arm64.tar.gz","hash":"$hash"}]}}]}"""
        val artifact = DotnetSource.parseChannel(releases, channels.first())!!
        assertEquals("8.0.34", artifact.version)
        assertEquals("https://x/arm64.tar.gz", artifact.url)
        assertEquals(ChecksumAlgorithm.SHA512, artifact.checksum!!.algorithm)
        assertTrue(artifact.isEndOfLife)
        assertEquals("8.0", artifact.channel)
    }

    @Test
    fun tmodloaderReleasesUseZipAssetAndDigest() {
        val json = """[
            {"tag_name":"v2026.11.2.1","prerelease":true,"draft":false,"published_at":"2026-12-01T09:04:00Z","html_url":"https://h/1",
             "assets":[{"name":"ExampleMod.zip","size":1,"browser_download_url":"https://d/e"},
                       {"name":"tModLoader.zip","size":61168235,"digest":"sha256:8acb5f4643fcb6c04c6b3a9927a34cf6e98a9abbaa6336e072f61707bcaed63d","browser_download_url":"https://d/t1"}]},
            {"tag_name":"v2026.10.3.1","prerelease":false,"draft":false,"html_url":"https://h/2",
             "assets":[{"name":"tModLoader.zip","size":61168136,"browser_download_url":"https://d/t2"}]},
            {"tag_name":"v9","prerelease":false,"draft":true,"assets":[{"name":"tModLoader.zip","size":5,"browser_download_url":"https://d/t3"}]}]"""
        val list = TModLoaderSource.parseReleases(json)
        assertEquals(listOf("2026.11.2.1", "2026.10.3.1"), list.map { it.version })
        assertTrue(list[0].prerelease)
        assertEquals("8acb5f4643fcb6c04c6b3a9927a34cf6e98a9abbaa6336e072f61707bcaed63d", list[0].checksum!!.hex)
        assertNull("no digest published -> size check only", list[1].checksum)
        assertEquals(61168136L, list[1].sizeBytes)
        assertEquals(ArchiveFormat.ZIP, list[1].format)
    }

    @Test
    fun terrariaVersionsAreKnownPlusListedAndInstallableAsManagedFiles() {
        assertEquals(listOf("1.4.6.2", "1.4.4.9"), TerrariaSource.parseNames("""["terraria-server-1462.zip","terraria-server-1462.zip","terraria-server-1449.zip","junk"]"""))
        val list = TerrariaSource.merge(listOf("1.4.6.3", "1.4.6.2"))
        assertEquals("a newer listed version comes first", "1.4.6.3", list.first().version)
        assertEquals(TerrariaServerPackage.KNOWN_VERSIONS.size + 1, list.size)
        assertEquals("1.4.2.3", list.last().version)
        val newest = list.first { it.version == "1.4.6.2" }
        assertEquals("https://terraria.org/api/download/pc-dedicated-server/terraria-server-1462.zip", newest.url)
        assertEquals(ArchiveFormat.ZIP_ENTRIES, newest.format)
        assertTrue(list.all { it.notInstallableReason == null })
        assertTrue(CompatibilityChecker.evaluate(newest, ARM64_DEVICE) is Compatibility.Unverified)
        val x86 = DeviceInfo(listOf("x86_64"), 64L * 1024 * 1024 * 1024)
        assertTrue(CompatibilityChecker.evaluate(newest, x86) is Compatibility.Incompatible)
    }

    @Test
    fun runtimeConfigGivesRequiredDotnet() {
        val json = """{"runtimeOptions":{"tfm":"net8.0","framework":{"name":"Microsoft.NETCore.App","version":"8.0.0"}}}"""
        assertEquals("8.0.0", InstallationManager.parseRuntimeConfig(json))
        assertNull(InstallationManager.parseRuntimeConfig("""{"runtimeOptions":{}}"""))
    }

    @Test
    fun oneFailingSourceDoesNotHideOthers() {
        val ok = object : CatalogSource {
            override val component = ComponentId.UBUNTU_24_04
            override fun fetch(http: HttpClient) = UbuntuSource.parseSums(
                "a91d5a93010193712d346d761372b7c9db6dfcf093893161c64ca107f05914f2 *ubuntu-base-24.04.5-base-arm64.tar.gz",
            )
        }
        val broken = object : CatalogSource {
            override val component = ComponentId.DEBIAN_13
            override fun fetch(http: HttpClient): List<RemoteArtifact> = throw HttpStatusException(503, server.url("/"))
        }
        val entries = Catalog.fetchAll(UrlConnectionHttpClient(), listOf(broken, ok))
        assertEquals("HTTP 503 from 127.0.0.1", entries[0].error)
        assertFalse(entries[1].artifacts.isEmpty())
    }

    @Test
    fun frpReleasesPreferLinuxArm64AssetAndSha256Digest() {
        val json = """[
            {"tag_name":"v0.73.0-alpha.1","prerelease":true,"draft":false,"html_url":"https://h/p",
             "assets":[{"name":"frp_0.73.0-alpha.1_linux_arm64.tar.gz","size":12000000,"digest":"sha256:${"a".repeat(64)}","browser_download_url":"https://d/p"}]},
            {"tag_name":"v0.72.1","prerelease":false,"draft":false,"published_at":"2026-12-11T16:18:37Z","html_url":"https://h/s",
             "assets":[{"name":"frp_0.72.1_android_arm64.tar.gz","size":13657152,"browser_download_url":"https://d/android"},
                       {"name":"frp_0.72.1_linux_arm64.tar.gz","size":13700000,"digest":"sha256:${"b".repeat(64)}","browser_download_url":"https://d/linux"}]},
            {"tag_name":"v0.71.0","prerelease":false,"draft":true,"assets":[{"name":"frp_0.71.0_linux_arm64.tar.gz","size":10,"browser_download_url":"https://d/d"}]}]"""
        val list = FrpSource.parseReleases(json)
        assertEquals(listOf("0.73.0-alpha.1", "0.72.1"), list.map { it.version })
        assertTrue(list[0].prerelease)
        assertFalse(list[1].prerelease)
        assertEquals("https://d/linux", list[1].url)
        assertEquals("arm64", list[1].architecture)
        assertEquals(ArchiveFormat.TAR_GZ, list[1].format)
        assertEquals("b".repeat(64), list[1].checksum!!.hex)
    }

    @Test
    fun arm32CatalogSourcesSelectArmhfAndLinuxArm() {
        val manifest = """{"schemaVersion":2,"layers":[{"mediaType":"application/vnd.oci.image.layer.v1.tar+gzip",
            "digest":"sha256:48fb00926fe468d83ca04ee6775f36350d17e0f328dfcb03aadb5de0c52ae3f6","size":28000000}]}"""
        val debianArm32 = DebianCatalogSource(GuestArch.ARM32)
        assertEquals("dist-arm32v7", debianArm32.branch)
        val debArtifact = debianArm32.buildArtifact("https://raw.githubusercontent.com/debuerreotype/docker-debian-artifacts/abc/trixie/slim/", "13.8", "armhf", "20261123", manifest)
        assertEquals("armhf", debArtifact.architecture)
        assertNull(debArtifact.notInstallableReason)

        val sums = """
            a91d5a93010193712d346d761372b7c9db6dfcf093893161c64ca107f05914f2 *ubuntu-base-24.04.5-base-arm64.tar.gz
            4fcee4d278f1c5232e085a021a85e4c6cef3853557a88d98ff380b5e5d5841bb *ubuntu-base-24.04.5-base-armhf.tar.gz
        """.trimIndent()
        val ubuntuArm32 = UbuntuCatalogSource(GuestArch.ARM32).parseSums(sums)
        assertEquals(1, ubuntuArm32.size)
        assertEquals("armhf", ubuntuArm32.single().architecture)
        assertEquals(UbuntuSource.BASE + "ubuntu-base-24.04.5-base-armhf.tar.gz", ubuntuArm32.single().url)

        val hash = "55a87aaf098481bc73082422a6bbbea0f796347076cfb74c8992685cb75d9a1d334313c9b013d726886086c22be11a234596edc43ecbb5057f585042acbc621d"
        val channel = DotnetCatalogSource.Channel("8.0", "8.0.34", "eol", "2026-11-10", "https://x/8.0/releases.json")
        val releases = """{"releases":[{"release-date":"2026-11-10","runtime":{"version":"8.0.34","files":[
            {"name":"dotnet-runtime-linux-arm64.tar.gz","rid":"linux-arm64","url":"https://x/arm64.tar.gz","hash":"$hash"},
            {"name":"dotnet-runtime-linux-arm.tar.gz","rid":"linux-arm","url":"https://x/arm.tar.gz","hash":"$hash"}]}}]}"""
        val dotnetArm32 = DotnetCatalogSource(GuestArch.ARM32).parseChannel(releases, channel)!!
        assertEquals("armhf", dotnetArm32.architecture)
        assertEquals("https://x/arm.tar.gz", dotnetArm32.url)

        val frpJson = """[{"tag_name":"v0.72.1","prerelease":false,"draft":false,"html_url":"https://h/s",
            "assets":[{"name":"frp_0.72.1_linux_arm64.tar.gz","size":13700000,"browser_download_url":"https://d/arm64"},
                      {"name":"frp_0.72.1_linux_arm_hf.tar.gz","size":13400000,"browser_download_url":"https://d/armhf"}]}]"""
        val frpArm32 = FrpCatalogSource(GuestArch.ARM32).parseReleases(frpJson)
        assertEquals(1, frpArm32.size)
        assertEquals("armhf", frpArm32.single().architecture)
        assertEquals("https://d/armhf", frpArm32.single().url)
    }

    @Test
    fun versionOrderIsNumeric() {
        assertTrue(VersionOrder.compare("24.04.10", "24.04.9") > 0)
        assertTrue(VersionOrder.compare("13.8+20261123", "13.8+20261101") > 0)
        assertTrue(VersionOrder.compare("10.0", "8.0") > 0)
        assertEquals(0, VersionOrder.compare("8.0.34", "8.0.34"))
    }
}
