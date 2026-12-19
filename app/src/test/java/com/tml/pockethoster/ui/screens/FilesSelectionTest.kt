package com.tml.pockethoster.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FilesSelectionTest {
    @Test
    fun everyChipIsAlwaysShownInOrder() {
        assertEquals(
            listOf(
                SelectionChip.COPY,
                SelectionChip.CUT,
                SelectionChip.MOVE,
                SelectionChip.ZIP,
                SelectionChip.EXPORT,
                SelectionChip.RENAME,
                SelectionChip.DELETE,
            ),
            FilesSelectionChips.shown,
        )
    }

    @Test
    fun nothingSelectedDisablesEveryChip() {
        for (chip in FilesSelectionChips.shown) {
            assertFalse(chip.name, FilesSelectionChips.enabled(chip, count = 0, canRemove = true, singleRenamable = true))
        }
    }

    @Test
    fun selectionEnablesChips() {
        for (chip in FilesSelectionChips.shown) {
            val expected = chip != SelectionChip.RENAME
            assertEquals(chip.name, expected, FilesSelectionChips.enabled(chip, count = 3, canRemove = true, singleRenamable = false))
        }
        assertTrue(FilesSelectionChips.enabled(SelectionChip.RENAME, count = 1, canRemove = true, singleRenamable = true))
    }

    @Test
    fun protectedItemsDisableCutMoveAndDelete() {
        val off = setOf(SelectionChip.CUT, SelectionChip.MOVE, SelectionChip.DELETE)
        for (chip in FilesSelectionChips.shown - SelectionChip.RENAME) {
            assertEquals(chip.name, chip !in off, FilesSelectionChips.enabled(chip, count = 2, canRemove = false, singleRenamable = false))
        }
    }

    @Test
    fun busyDisablesEverything() {
        for (chip in FilesSelectionChips.shown) {
            assertFalse(FilesSelectionChips.enabled(chip, count = 1, canRemove = true, singleRenamable = true, busy = true))
        }
    }

    @Test
    fun breadcrumbTargets() {
        // Home › Server › world › backups (4 segments)
        assertEquals(BreadcrumbTarget.ServerList, Breadcrumb.target(0, 4))
        assertEquals(BreadcrumbTarget.Folder(0), Breadcrumb.target(1, 4))
        assertEquals(BreadcrumbTarget.Folder(1), Breadcrumb.target(2, 4))
        assertEquals(BreadcrumbTarget.Current, Breadcrumb.target(3, 4))
        // At the server's own folder: Home › Server
        assertEquals(BreadcrumbTarget.ServerList, Breadcrumb.target(0, 2))
        assertEquals(BreadcrumbTarget.Current, Breadcrumb.target(1, 2))
        // The server list itself: only "Home", already shown.
        assertEquals(BreadcrumbTarget.Current, Breadcrumb.target(0, 1))
        assertEquals(BreadcrumbTarget.Current, Breadcrumb.target(-1, 3))
    }
}
