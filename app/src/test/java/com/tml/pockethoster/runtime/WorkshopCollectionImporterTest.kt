package com.tml.pockethoster.runtime

import com.tml.pockethoster.domain.TerrariaTextCleaner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkshopCollectionImporterTest {
    @Test
    fun extractsCollectionIdsFromUrlsSteamUrisAndRawNumbers() {
        assertEquals("2824688072", WorkshopCollectionImporter.extractCollectionId("2824688072"))
        assertEquals(
            "3423915382",
            WorkshopCollectionImporter.extractCollectionId("https://steamcommunity.com/sharedfiles/filedetails/?id=3423915382&searchtext=calamity"),
        )
        assertEquals(
            "3430623153",
            WorkshopCollectionImporter.extractCollectionId("steam://url/CommunityFilePage/3430623153"),
        )
        assertNull(WorkshopCollectionImporter.extractCollectionId("not a collection"))
        assertNull(WorkshopCollectionImporter.extractCollectionId("123"))
    }

    @Test
    fun parsesSteamGetCollectionDetailsJsonResponse() {
        val sample = """
            {
              "response": {
                "result": 1,
                "collectiondetails": [
                  {
                    "publishedfileid": "999999999",
                    "result": 1,
                    "children": [
                      { "publishedfileid": "2824688072", "sortorder": 0, "filetype": 0 },
                      { "publishedfileid": "2563309347", "sortorder": 1, "filetype": 0 },
                      { "publishedfileid": "2824688072", "sortorder": 2, "filetype": 0 },
                      { "publishedfileid": "invalid", "sortorder": 3, "filetype": 0 }
                    ]
                  }
                ]
              }
            }
        """.trimIndent()
        assertEquals(
            listOf("2824688072", "2563309347"),
            WorkshopCollectionImporter.parseCollectionChildIds(sample),
        )
    }

    @Test
    fun terrariaTextCleanerStripsSteamBbCodeClosingTagsImagesAndBullets() {
        val raw = """
            [h1]Drop Alerts[/h1]
            Based on [url=https://steamcommunity.com/id/test]Pearlie's Mod[/url]
            [list]
            [*] Uses Terraria Localization
            [*] Entirely server-side
            [/list]
            [img]https://raw.githubusercontent.com/xNarnia/Gif-Repo/Preview.png[/img]
            [c/FFAA00:Gold Text]
        """.trimIndent()
        val cleaned = TerrariaTextCleaner.stripTags(raw)
        assertFalse("Should not contain [/url]: $cleaned", cleaned.contains("[/url]"))
        assertFalse("Should not contain [/img]: $cleaned", cleaned.contains("[/img]"))
        assertFalse("Should not contain raw img URL: $cleaned", cleaned.contains("Preview.png"))
        assertTrue("Should convert [*] bullets: $cleaned", cleaned.contains("• Uses Terraria Localization"))
        assertTrue("Should preserve colored text: $cleaned", cleaned.contains("Gold Text"))
    }
}
