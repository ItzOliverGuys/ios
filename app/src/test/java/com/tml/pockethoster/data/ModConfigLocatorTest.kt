package com.tml.pockethoster.data

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ModConfigLocatorTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun findsModConfigsByExactAndPrefixedNamesAndStripsModPrefix() {
        val dir = tempFolder.newFolder("ModConfigs")
        File(dir, "CalamityMod_CalamityConfig.json").writeText("{}")
        File(dir, "CalamityMod_ClientConfig.hjson").writeText("{}")
        File(dir, "CalamityMod.json").writeText("{}")
        File(dir, "CalamityModMusic_MusicConfig.json").writeText("{}")
        File(dir, "MagicStorage_StorageConfigServer.json").writeText("{}")
        File(dir, "notes.txt").writeText("ignore me")

        val calamity = ModConfigLocator.findConfigsForMod(dir, "CalamityMod")
        assertEquals(
            listOf("CalamityConfig.json", "CalamityMod.json", "ClientConfig.hjson"),
            calamity.map { it.displayName },
        )
        assertEquals(
            listOf("SaveData", "ModConfigs", "CalamityMod_CalamityConfig.json"),
            calamity.first().relativePath,
        )

        val all = ModConfigLocator.listAllConfigs(dir)
        assertEquals(5, all.size)
        assertTrue(all.none { it.fileName == "notes.txt" })
    }

    @Test
    fun missingDirectoryReturnsEmptyList() {
        val missing = File(tempFolder.root, "DoesNotExist")
        assertTrue(ModConfigLocator.findConfigsForMod(missing, "CalamityMod").isEmpty())
        assertTrue(ModConfigLocator.listAllConfigs(missing).isEmpty())
    }
}
