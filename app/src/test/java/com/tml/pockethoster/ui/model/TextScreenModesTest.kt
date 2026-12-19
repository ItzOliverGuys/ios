package com.tml.pockethoster.ui.model

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TextScreenModesTest {
    @Test
    fun filesOpenInTheViewerUnlessADraftWasRestored() {
        assertEquals(TextScreenMode.View, TextScreenModes.initialMode(hasDraft = false, readOnly = false))
        assertEquals(TextScreenMode.Edit, TextScreenModes.initialMode(hasDraft = true, readOnly = false))
        assertEquals(TextScreenMode.View, TextScreenModes.initialMode(hasDraft = true, readOnly = true))
    }

    @Test
    fun editIsOfferedOnlyForLoadedWritableFiles() {
        assertTrue(TextScreenModes.canEdit(loaded = true, readOnly = false))
        assertFalse(TextScreenModes.canEdit(loaded = true, readOnly = true))
        assertFalse(TextScreenModes.canEdit(loaded = false, readOnly = false))
    }

    @Test
    fun backClearsSearchThenLeavesEditThenCloses() {
        assertEquals(
            TextScreenBack.ClearSearch,
            TextScreenModes.onBack(TextScreenMode.Edit, dirty = true, searchActive = true),
        )
        assertEquals(
            TextScreenBack.ConfirmUnsaved,
            TextScreenModes.onBack(TextScreenMode.Edit, dirty = true, searchActive = false),
        )
        assertEquals(
            TextScreenBack.ExitEdit,
            TextScreenModes.onBack(TextScreenMode.Edit, dirty = false, searchActive = false),
        )
        assertEquals(
            TextScreenBack.Close,
            TextScreenModes.onBack(TextScreenMode.View, dirty = false, searchActive = false),
        )
    }

    @Test
    fun saveAndDiscardReturnToTheViewer() {
        assertEquals(TextScreenMode.View, TextScreenModes.afterSave())
        assertEquals(TextScreenMode.View, TextScreenModes.afterDiscard())
    }

    @Test
    fun typeLabelIsTheUpperCaseExtension() {
        assertEquals("PROPERTIES", TextScreenModes.typeLabel("server.properties"))
        assertEquals("TXT", TextScreenModes.typeLabel("serverconfig.txt"))
        assertEquals("TEXT", TextScreenModes.typeLabel("README"))
        assertEquals("TEXT", TextScreenModes.typeLabel(".bashrc"))
        assertEquals("TEXT", TextScreenModes.typeLabel("trailing."))
    }

    @Test
    fun lineStartsAndLineOf() {
        val starts = TextScreenModes.lineStarts("ab\n\ncd\n")
        assertArrayEquals(intArrayOf(0, 3, 4, 7), starts)
        assertArrayEquals(intArrayOf(0), TextScreenModes.lineStarts(""))
        assertEquals(0, TextScreenModes.lineOf(starts, 0))
        assertEquals(0, TextScreenModes.lineOf(starts, 2))
        assertEquals(1, TextScreenModes.lineOf(starts, 3))
        assertEquals(2, TextScreenModes.lineOf(starts, 5))
        assertEquals(3, TextScreenModes.lineOf(starts, 7))
    }
}
