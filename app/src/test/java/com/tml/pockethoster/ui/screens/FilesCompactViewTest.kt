package com.tml.pockethoster.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Test

class FilesCompactViewTest {
    @Test
    fun inlineDetailJoinsSizeAndDate() {
        assertEquals("1.2 MB · 5 min. ago", compactFileDetail("1.2 MB", "5 min. ago"))
    }

    @Test
    fun inlineDetailLeavesOutMissingParts() {
        assertEquals("3 items", compactFileDetail("3 items", null))
        assertEquals("5 min. ago", compactFileDetail(null, "5 min. ago"))
        assertEquals("5 min. ago", compactFileDetail(" ", "5 min. ago"))
        assertEquals("", compactFileDetail(null, null))
    }
}
