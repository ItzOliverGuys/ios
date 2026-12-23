package com.tml.pockethoster.data

import com.tml.pockethoster.domain.LinuxEnvironment
import com.tml.pockethoster.domain.ServerDraft
import com.tml.pockethoster.domain.ServerSoftware
import com.tml.pockethoster.domain.WorldDifficulty
import com.tml.pockethoster.domain.WorldSize
import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ServerRepositoryTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun draft(
        name: String = "Sample Server",
        software: ServerSoftware = ServerSoftware.TERRARIA,
        worldName: String = "Main World",
    ) = ServerDraft(
        name = name,
        software = software,
        worldName = worldName,
        worldSize = WorldSize.LARGE,
        difficulty = WorldDifficulty.MASTER,
        seed = "lime-seed",
        maxPlayers = 12,
        port = 7850,
    )

    @Test
    fun createdServerPersistsAcrossRepositoryInstances() {
        val filesDir = tempFolder.newFolder("files")
        val repository = ServerRepository(filesDir)

        val created = repository.createServer(draft(name = "  My Terraria Server  "))

        assertTrue(created.id.isNotBlank())
        assertEquals("My Terraria Server", created.name)
        assertEquals(ServerSoftware.TERRARIA, created.software)
        assertNull(created.version)
        assertEquals("Main World", created.world.worldName)
        assertEquals(WorldSize.LARGE, created.world.worldSize)
        assertEquals(WorldDifficulty.MASTER, created.world.difficulty)
        assertEquals("lime-seed", created.world.seed)
        assertEquals(12, created.world.maxPlayers)
        assertEquals(7850, created.world.port)

        val serverDir = File(filesDir, "servers/${created.id}")
        assertTrue(serverDir.isDirectory)
        // The profile is kept outside the server's (exposed) files folder, which starts empty.
        assertTrue(File(filesDir, "profiles/${created.id}/server.properties").isFile)
        assertEquals(0, serverDir.list()!!.size)

        val reloaded = ServerRepository(filesDir).loadServers()
        assertEquals(listOf(created), reloaded)
    }

    @Test
    fun createsAndLoadsBothSoftwareTypesWithUniqueIds() {
        val filesDir = tempFolder.newFolder("files")
        val repository = ServerRepository(filesDir)

        val terraria = repository.createServer(draft(name = "Terraria", software = ServerSoftware.TERRARIA))
        val tmodloader = repository.createServer(
            draft(name = "tModLoader", software = ServerSoftware.TMODLOADER, worldName = "Modded World"),
        )

        assertTrue(terraria.id != tmodloader.id)

        val reloaded = ServerRepository(filesDir).loadServers()
        assertEquals(2, reloaded.size)
        assertEquals(setOf(ServerSoftware.TERRARIA, ServerSoftware.TMODLOADER), reloaded.map { it.software }.toSet())
        assertNotNull(reloaded.firstOrNull { it.id == terraria.id && it.name == "Terraria" })
        assertNotNull(reloaded.firstOrNull { it.id == tmodloader.id && it.name == "tModLoader" })
    }

    @Test
    fun invalidDraftIsRejectedWithoutCreatingServerDirectory() {
        val filesDir = tempFolder.newFolder("files")
        val repository = ServerRepository(filesDir)

        assertThrows(IllegalArgumentException::class.java) {
            repository.createServer(draft(name = " ", worldName = ""))
        }

        assertTrue(repository.loadServers().isEmpty())
        assertTrue(!File(filesDir, "servers").exists())
    }

    @Test
    fun corruptOrForeignDirectoryIsIgnoredDuringLoad() {
        val filesDir = tempFolder.newFolder("files")
        val repository = ServerRepository(filesDir)
        val created = repository.createServer(draft())

        val brokenDir = File(filesDir, "servers/broken").apply { mkdirs() }
        File(brokenDir, "server.properties").writeText("not a valid config")
        val brokenProfile = File(filesDir, "profiles/broken").apply { mkdirs() }
        File(brokenProfile, "server.properties").writeText("not a valid config")

        val reloaded = repository.loadServers()
        assertEquals(listOf(created), reloaded)
    }

    @Test
    fun loadServerReturnsSavedProfileAndNullForMissingOrCorruptProfile() {
        val filesDir = tempFolder.newFolder("files")
        val repository = ServerRepository(filesDir)
        val created = repository.createServer(draft())
        val corrupt = repository.createServer(draft(name = "Corrupt"))

        assertEquals(created, repository.loadServer(created.id))
        assertNull(repository.loadServer("missing"))
        assertNull(repository.loadServer("../outside"))

        File(filesDir, "profiles/${corrupt.id}/server.properties").writeText("not a valid config")
        assertNull(repository.loadServer(corrupt.id))
    }

    @Test
    fun updateServerPersistsChangesPreservingIdentityDataDirectoryAndOtherProfiles() {
        val filesDir = tempFolder.newFolder("files")
        val repository = ServerRepository(filesDir)
        val original = repository.createServer(draft(name = "Original", worldName = "Old World"))
        val other = repository.createServer(draft(name = "Other", software = ServerSoftware.TMODLOADER))

        val marker = File(filesDir, "servers/${original.id}/world.wld")
        marker.writeText("existing world data")

        val updated = repository.updateServer(
            original.id,
            draft(
                name = "  Updated Server  ",
                worldName = "  New World  ",
            ).copy(
                worldSize = WorldSize.SMALL,
                difficulty = WorldDifficulty.JOURNEY,
                seed = "new-seed",
                maxPlayers = 20,
                port = 9999,
            ),
        )

        assertEquals(original.id, updated.id)
        assertEquals(original.createdAt, updated.createdAt)
        assertEquals("Updated Server", updated.name)
        assertEquals(ServerSoftware.TERRARIA, updated.software)
        assertEquals("New World", updated.world.worldName)
        assertEquals(WorldSize.SMALL, updated.world.worldSize)
        assertEquals(WorldDifficulty.JOURNEY, updated.world.difficulty)
        assertEquals("new-seed", updated.world.seed)
        assertEquals(20, updated.world.maxPlayers)
        assertEquals(9999, updated.world.port)
        assertEquals("existing world data", marker.readText())

        val reloadedRepository = ServerRepository(filesDir)
        assertEquals(updated, reloadedRepository.loadServer(original.id))
        assertEquals(other, reloadedRepository.loadServer(other.id))
        assertEquals(2, reloadedRepository.loadServers().size)
    }

    @Test
    fun serverSettingsLoadAndSavePreserveIdentitySoftwareVersionAndOtherProfiles() {
        val filesDir = tempFolder.newFolder("files")
        val repository = ServerRepository(filesDir)
        val terraria = repository.createServer(
            draft(name = "Terraria", software = ServerSoftware.TERRARIA, worldName = "Alpha")
                .copy(version = "1.4.4.9"),
        )
        val tmodloader = repository.createServer(
            draft(name = "tModLoader", software = ServerSoftware.TMODLOADER, worldName = "Beta")
                .copy(version = "2026.1"),
        )
        val marker = File(filesDir, "servers/${terraria.id}/world.wld")
        marker.writeText("keep")

        val loaded = requireNotNull(ServerRepository(filesDir).loadServer(terraria.id))
        assertNotNull(loaded)
        assertEquals("1.4.4.9", loaded.version)

        val saved = repository.updateServer(
            loaded.id,
            ServerDraft(
                name = "Terraria Settings Updated",
                software = loaded.software,
                version = loaded.version,
                worldName = "Gamma",
                worldSize = WorldSize.MEDIUM,
                difficulty = WorldDifficulty.EXPERT,
                seed = "settings-seed",
                maxPlayers = 24,
                port = 7778,
            ),
        )

        assertEquals(loaded.id, saved.id)
        assertEquals(loaded.createdAt, saved.createdAt)
        assertEquals(loaded.software, saved.software)
        assertEquals(loaded.version, saved.version)
        assertEquals("Terraria Settings Updated", saved.name)
        assertEquals("Gamma", saved.world.worldName)
        assertEquals(WorldSize.MEDIUM, saved.world.worldSize)
        assertEquals(WorldDifficulty.EXPERT, saved.world.difficulty)
        assertEquals("settings-seed", saved.world.seed)
        assertEquals(24, saved.world.maxPlayers)
        assertEquals(7778, saved.world.port)
        assertEquals("keep", marker.readText())

        val reloaded = ServerRepository(filesDir)
        assertEquals(saved, reloaded.loadServer(terraria.id))
        assertEquals(tmodloader, reloaded.loadServer(tmodloader.id))
        assertEquals(2, reloaded.loadServers().size)
    }

    @Test
    fun updateServerRejectsSoftwareChangeAndPreservesStoredSoftware() {
        val filesDir = tempFolder.newFolder("files")
        val repository = ServerRepository(filesDir)
        val terraria = repository.createServer(draft(name = "Terraria", software = ServerSoftware.TERRARIA))
        val tmodloader = repository.createServer(
            draft(name = "tModLoader", software = ServerSoftware.TMODLOADER),
        )

        assertThrows(IllegalArgumentException::class.java) {
            repository.updateServer(
                terraria.id,
                draft(name = "Renamed", software = ServerSoftware.TMODLOADER),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            repository.updateServer(
                tmodloader.id,
                draft(name = "Renamed", software = ServerSoftware.TERRARIA),
            )
        }

        val reloadedRepository = ServerRepository(filesDir)
        assertEquals(terraria, reloadedRepository.loadServer(terraria.id))
        assertEquals(tmodloader, reloadedRepository.loadServer(tmodloader.id))
    }

    @Test
    fun updateServerRejectsInvalidConfigurationAndLeavesProfileUnchanged() {
        val filesDir = tempFolder.newFolder("files")
        val repository = ServerRepository(filesDir)
        val original = repository.createServer(draft())

        assertThrows(IllegalArgumentException::class.java) {
            repository.updateServer(
                original.id,
                draft(name = " ", worldName = "bad/world").copy(maxPlayers = 0, port = 70000),
            )
        }

        assertEquals(original, ServerRepository(filesDir).loadServer(original.id))
    }

    @Test
    fun updateServerFailsSafelyForMissingOrCorruptedProfile() {
        val filesDir = tempFolder.newFolder("files")
        val repository = ServerRepository(filesDir)
        val corrupt = repository.createServer(draft(name = "Corrupt"))
        val corruptFile = File(filesDir, "profiles/${corrupt.id}/server.properties")
        corruptFile.writeText("not a valid config")

        assertThrows(IOException::class.java) {
            repository.updateServer(corrupt.id, draft(name = "Renamed"))
        }
        assertEquals("not a valid config", corruptFile.readText())

        assertThrows(IOException::class.java) {
            repository.updateServer("missing", draft(name = "Renamed"))
        }
        assertFalse(File(filesDir, "servers/missing").exists())
    }

    @Test
    fun deleteServerRemovesOnlySelectedProfileAndItsDirectory() {
        val filesDir = tempFolder.newFolder("files")
        val repository = ServerRepository(filesDir)
        val selected = repository.createServer(draft(name = "Selected"))
        val other = repository.createServer(draft(name = "Other"))
        val selectedDir = File(filesDir, "servers/${selected.id}")
        File(selectedDir, "world.wld").writeText("data to delete")

        repository.deleteServer(selected.id)

        assertFalse(selectedDir.exists())
        assertFalse(File(filesDir, "profiles/${selected.id}").exists())
        assertNull(repository.loadServer(selected.id))
        assertEquals(other, repository.loadServer(other.id))
        assertTrue(File(filesDir, "servers/${other.id}").isDirectory)
        assertEquals(listOf(other), repository.loadServers())
    }

    @Test
    fun deleteServerRejectsUnsafeIdsAndDoesNotDeleteOutsideServersDirectory() {
        val filesDir = tempFolder.newFolder("files")
        val repository = ServerRepository(filesDir)
        val outside = File(filesDir, "outside").apply { mkdirs() }
        val marker = File(outside, "keep.txt").apply { writeText("keep") }

        listOf(
            "",
            ".",
            "..",
            "../outside",
            "nested/server",
            outside.absolutePath,
        ).forEach { unsafeId ->
            assertThrows(IllegalArgumentException::class.java) {
                repository.deleteServer(unsafeId)
            }
        }

        assertTrue(outside.isDirectory)
        assertEquals("keep", marker.readText())
    }

    @Test
    fun deleteServerOnMissingProfileIsNoOpAndLeavesOtherProfilesUntouched() {
        val filesDir = tempFolder.newFolder("files")
        val repository = ServerRepository(filesDir)
        val other = repository.createServer(draft(name = "Other"))

        repository.deleteServer("missing")

        assertEquals(other, repository.loadServer(other.id))
    }

    // --- Moving profiles out of the exposed server folders -----------------------------------

    /** Puts [id]'s profile where versions before Phase 3.5 kept it: inside the server folder. */
    private fun moveProfileToLegacyLocation(filesDir: File, id: String): File {
        val profile = File(filesDir, "profiles/$id/server.properties")
        val legacy = File(filesDir, "servers/$id/server.properties")
        legacy.parentFile!!.mkdirs()
        profile.copyTo(legacy)
        File(filesDir, "profiles/$id").deleteRecursively()
        return legacy
    }

    @Test
    fun legacyProfileInsideServerFolderIsMovedOutAndServerFilesStay() {
        val filesDir = tempFolder.newFolder("files")
        val created = ServerRepository(filesDir).createServer(draft(name = "Old"))
        val legacy = moveProfileToLegacyLocation(filesDir, created.id)
        File(legacy.parentFile, "server.properties.tmp").writeText("leftover")
        val world = File(filesDir, "servers/${created.id}/world.wld").apply { writeText("world") }

        var notified = 0
        val repository = ServerRepository(filesDir) { notified++ }
        assertEquals(listOf(created), repository.loadServers())

        assertFalse(legacy.exists())
        assertFalse(File(legacy.parentFile, "server.properties.tmp").exists())
        assertTrue(File(filesDir, "profiles/${created.id}/server.properties").isFile)
        assertEquals("world", world.readText())
        assertEquals(setOf("world.wld"), File(filesDir, "servers/${created.id}").list()!!.toSet())
        assertEquals(1, notified)

        // Running it again changes nothing.
        assertEquals(0, ServerRepository(filesDir).migrateProfilesOutOfServerFolders())
        assertEquals(created, ServerRepository(filesDir).loadServer(created.id))
    }

    @Test
    fun interruptedProfileMoveIsFinishedWithoutLosingTheProfile() {
        val filesDir = tempFolder.newFolder("files")
        val created = ServerRepository(filesDir).createServer(draft(name = "Halfway"))
        // Interrupted after the new copy was written but before the old one was removed.
        File(filesDir, "profiles/${created.id}/server.properties")
            .copyTo(File(filesDir, "servers/${created.id}/server.properties"))

        val repository = ServerRepository(filesDir)
        assertEquals(created, repository.loadServer(created.id))
        assertFalse(File(filesDir, "servers/${created.id}/server.properties").exists())
        assertTrue(File(filesDir, "profiles/${created.id}/server.properties").isFile)
    }

    @Test
    fun serverPropertiesThatIsNotAnAppProfileIsLeftAlone() {
        val filesDir = tempFolder.newFolder("files")
        val created = ServerRepository(filesDir).createServer(draft(name = "Game"))
        // A server.properties written by server software, not by this app.
        val userFile = File(filesDir, "servers/${created.id}/server.properties")
        userFile.writeText("motd=Hello\nmax-players=8\n")

        val repository = ServerRepository(filesDir)
        assertEquals(created, repository.loadServer(created.id))
        assertEquals("motd=Hello\nmax-players=8\n", userFile.readText())
    }

    @Test
    fun unreadableProfileInProfilesIsNeverOverwrittenByTheLegacyCopy() {
        val filesDir = tempFolder.newFolder("files")
        val created = ServerRepository(filesDir).createServer(draft(name = "Keep"))
        val legacy = moveProfileToLegacyLocation(filesDir, created.id)
        val broken = File(filesDir, "profiles/${created.id}/server.properties")
        broken.parentFile!!.mkdirs()
        broken.writeText("broken")

        ServerRepository(filesDir).migrateProfilesOutOfServerFolders()

        assertEquals("broken", broken.readText())
        assertTrue(legacy.isFile)
    }

    @Test
    fun serverChangesAreAnnouncedForTheDocumentProvider() {
        val filesDir = tempFolder.newFolder("files")
        var notified = 0
        val repository = ServerRepository(filesDir) { notified++ }
        val created = repository.createServer(draft())
        assertEquals(1, notified)
        repository.updateServer(created.id, draft(name = "Renamed"))
        assertEquals(2, notified)
        repository.updateServer(created.id, draft(name = "Renamed").copy(maxPlayers = 3))
        assertEquals(2, notified)
        repository.deleteServer(created.id)
        assertEquals(3, notified)
    }

    @Test
    fun deleteServerDoesNotFollowLinksOutOfTheServerFolder() {
        val filesDir = tempFolder.newFolder("files")
        val outside = tempFolder.newFolder("outside")
        val keep = File(outside, "keep.txt").apply { writeText("keep") }
        val repository = ServerRepository(filesDir)
        val created = repository.createServer(draft())
        val linked = runCatching {
            java.nio.file.Files.createSymbolicLink(
                File(filesDir, "servers/${created.id}/link").toPath(),
                outside.toPath(),
            )
        }.isSuccess

        repository.deleteServer(created.id)

        assertFalse(File(filesDir, "servers/${created.id}").exists())
        if (linked) assertEquals("keep", keep.readText())
    }

    @Test
    fun linuxEnvironmentRuntimeAndVersionRoundTrip() {
        val filesDir = tempFolder.newFolder("files")
        val created = ServerRepository(filesDir).createServer(
            draft(software = ServerSoftware.TMODLOADER).copy(
                version = "2026.10.3.1",
                linuxEnvironment = LinuxEnvironment.DEBIAN_13,
                dotnetRuntime = "8.0.34",
            ),
        )
        val text = File(filesDir, "profiles/${created.id}/server.properties").readText()
        assertTrue(text.contains("linuxEnvironment=debian-13"))
        assertTrue(text.contains("dotnetRuntime=8.0.34"))
        val reloaded = ServerRepository(filesDir).loadServer(created.id)!!
        assertEquals("2026.10.3.1", reloaded.version)
        assertEquals(LinuxEnvironment.DEBIAN_13, reloaded.linuxEnvironment)
        assertEquals("8.0.34", reloaded.dotnetRuntime)
        assertEquals(created, reloaded)
    }

    @Test
    fun savedUbuntuProfileLoadsAsDebian() {
        val filesDir = tempFolder.newFolder("files")
        val created = ServerRepository(filesDir).createServer(
            draft(software = ServerSoftware.TMODLOADER).copy(linuxEnvironment = LinuxEnvironment.DEBIAN_13),
        )
        val file = File(filesDir, "profiles/${created.id}/server.properties")
        file.writeText(file.readText().replace("linuxEnvironment=debian-13", "linuxEnvironment=ubuntu-24.04"))
        val reloaded = ServerRepository(filesDir).loadServer(created.id)!!
        assertEquals(LinuxEnvironment.DEBIAN_13, reloaded.linuxEnvironment)
    }

    @Test
    fun profileWithoutNewKeysStillLoadsAndIsNotRewritten() {
        val filesDir = tempFolder.newFolder("files")
        val id = "11111111-2222-3333-4444-555555555555"
        val profile = File(filesDir, "profiles/$id/server.properties")
        profile.parentFile!!.mkdirs()
        File(filesDir, "servers/$id").mkdirs()
        // A profile written before the Linux environment and .NET runtime were saved.
        val legacy = """
            id=$id
            name=Old Server
            software=tmodloader
            version=
            createdAt=1700000000000
            worldName=Old World
            worldSize=MEDIUM
            difficulty=EXPERT
            seed=
            maxPlayers=8
            port=7777
        """.trimIndent() + "\n"
        profile.writeText(legacy)
        val loaded = ServerRepository(filesDir).loadServers().single()
        assertEquals("Old Server", loaded.name)
        assertNull(loaded.version)
        assertNull(loaded.linuxEnvironment)
        assertNull(loaded.dotnetRuntime)
        // Loading never rewrites an existing profile.
        assertEquals(legacy, profile.readText())
    }

    @Test
    fun unknownLinuxEnvironmentReadsAsUnsetInsteadOfHidingTheProfile() {
        val filesDir = tempFolder.newFolder("files")
        val repository = ServerRepository(filesDir)
        val created = repository.createServer(draft().copy(linuxEnvironment = LinuxEnvironment.DEBIAN_13))
        val profile = File(filesDir, "profiles/${created.id}/server.properties")
        profile.writeText(profile.readText().replace("linuxEnvironment=debian-13", "linuxEnvironment=alpine-99"))
        val loaded = ServerRepository(filesDir).loadServer(created.id)!!
        assertNull(loaded.linuxEnvironment)
    }

    @Test
    fun profileWithoutEnvironmentDoesNotWriteTheKeys() {
        val filesDir = tempFolder.newFolder("files")
        val created = ServerRepository(filesDir).createServer(draft())
        val text = File(filesDir, "profiles/${created.id}/server.properties").readText()
        assertFalse(text.contains("linuxEnvironment"))
        assertFalse(text.contains("dotnetRuntime"))
    }

    @Test
    fun editingKeepsLinuxEnvironmentAndRuntime() {
        val filesDir = tempFolder.newFolder("files")
        val repository = ServerRepository(filesDir)
        val created = repository.createServer(
            draft().copy(linuxEnvironment = LinuxEnvironment.DEBIAN_13, dotnetRuntime = "8.0.34"),
        )
        val updated = repository.updateServer(created.id, draft(name = "Renamed"))
        assertEquals(LinuxEnvironment.DEBIAN_13, updated.linuxEnvironment)
        assertEquals("8.0.34", updated.dotnetRuntime)
        assertEquals(updated, ServerRepository(filesDir).loadServer(created.id))
    }

    @Test
    fun ramAllocationIsSavedClampedKeptByEditsAndCanReturnToAutomatic() {
        val filesDir = tempFolder.newFolder("files")
        val repository = ServerRepository(filesDir)
        val server = repository.createServer(draft())
        assertNull(server.memoryLimitMb)

        assertEquals(3072, repository.setMemoryLimit(server.id, 3072).memoryLimitMb)
        assertEquals(3072, ServerRepository(filesDir).loadServer(server.id)?.memoryLimitMb)

        // Editing other settings keeps it.
        repository.updateServer(server.id, draft(name = "Renamed"))
        assertEquals(3072, ServerRepository(filesDir).loadServer(server.id)?.memoryLimitMb)

        // Out-of-range values are clamped to 768 MB .. 16 GB.
        assertEquals(16384, repository.setMemoryLimit(server.id, 50_000).memoryLimitMb)
        assertEquals(768, repository.setMemoryLimit(server.id, 1).memoryLimitMb)

        assertNull(repository.setMemoryLimit(server.id, null).memoryLimitMb)
        assertNull(ServerRepository(filesDir).loadServer(server.id)?.memoryLimitMb)
    }

    @Test
    fun passwordIsSavedKeptOnEditAndClearable() {
        val filesDir = tempFolder.newFolder("files")
        val repository = ServerRepository(filesDir)
        val server = repository.createServer(draft())
        assertEquals("", server.password)

        assertEquals("let me in", repository.setPassword(server.id, "let me in").password)
        assertEquals("let me in", ServerRepository(filesDir).loadServer(server.id)?.password)

        // Editing other settings keeps it.
        repository.updateServer(server.id, draft(name = "Renamed"))
        assertEquals("let me in", ServerRepository(filesDir).loadServer(server.id)?.password)

        // Invalid passwords are refused and change nothing.
        assertThrows(IllegalArgumentException::class.java) { repository.setPassword(server.id, "two\nlines") }
        assertEquals("let me in", ServerRepository(filesDir).loadServer(server.id)?.password)

        assertEquals("", repository.setPassword(server.id, "").password)
        assertEquals("", ServerRepository(filesDir).loadServer(server.id)?.password)
    }

    @Test
    fun motdIsSavedTrimmedAndKeptOnEdit() {
        val filesDir = tempFolder.newFolder("files-motd")
        val repository = ServerRepository(filesDir)
        val server = repository.createServer(draft())
        assertEquals("", server.motd)
        assertEquals("Hello", repository.setMotd(server.id, "  Hello ").motd)
        repository.updateServer(server.id, draft(name = "Renamed"))
        assertEquals("Hello", ServerRepository(filesDir).loadServer(server.id)?.motd)
        assertThrows(IllegalArgumentException::class.java) { repository.setMotd(server.id, "a\nb") }
        assertEquals("", repository.setMotd(server.id, "").motd)
    }

    @Test
    fun createServerSavesTheWizardsMemoryChoice() {
        val filesDir = tempFolder.newFolder("files-create-ram")
        val repository = ServerRepository(filesDir)

        val automatic = repository.createServer(draft(name = "Auto"))
        assertNull(automatic.memoryLimitMb)
        assertNull(ServerRepository(filesDir).loadServer(automatic.id)?.memoryLimitMb)

        val chosen = repository.createServer(draft(name = "Chosen").copy(memoryLimitMb = 3072))
        assertEquals(3072, chosen.memoryLimitMb)
        assertEquals(3072, ServerRepository(filesDir).loadServer(chosen.id)?.memoryLimitMb)

        // Off-step values snap to the slider, like Server settings.
        assertEquals(16384, repository.createServer(draft(name = "Big").copy(memoryLimitMb = 99_999)).memoryLimitMb)
    }
}
