package com.tml.pockethoster.ui.model

import java.util.Locale

/** Whether the file screen shows the read-only viewer or the editor. */
enum class TextScreenMode { View, Edit }

/** What the back button (or the top bar's back arrow) does in the file screen. */
enum class TextScreenBack {
    /** A search query is active: clear it first. */
    ClearSearch,

    /** Editing with unsaved changes: ask to save, discard or keep editing. */
    ConfirmUnsaved,

    /** Editing with nothing changed: back to the viewer. */
    ExitEdit,

    /** In the viewer: leave the file. */
    Close,
}

/**
 * The view ↔ edit rules of the file screen, kept free of Compose so they can be unit tested.
 * A file always opens in the viewer; Edit switches the same screen into the editor; Save and an
 * unchanged back return to the viewer.
 */
object TextScreenModes {
    /** The mode a file opens in. An unsaved draft restored after rotation reopens the editor. */
    fun initialMode(hasDraft: Boolean, readOnly: Boolean): TextScreenMode =
        if (hasDraft && !readOnly) TextScreenMode.Edit else TextScreenMode.View

    /** Whether Edit is offered: the file loaded as text and is not a log the server is writing. */
    fun canEdit(loaded: Boolean, readOnly: Boolean): Boolean = loaded && !readOnly

    fun onBack(mode: TextScreenMode, dirty: Boolean, searchActive: Boolean): TextScreenBack = when {
        searchActive -> TextScreenBack.ClearSearch
        mode == TextScreenMode.Edit && dirty -> TextScreenBack.ConfirmUnsaved
        mode == TextScreenMode.Edit -> TextScreenBack.ExitEdit
        else -> TextScreenBack.Close
    }

    /** The mode after a successful save. */
    fun afterSave(): TextScreenMode = TextScreenMode.View

    /** The mode after the user discards their changes. */
    fun afterDiscard(): TextScreenMode = TextScreenMode.View

    /**
     * The type label in the viewer's subtitle: the upper-case extension ("PROPERTIES", "TXT"),
     * or "TEXT" for a file without one.
     */
    fun typeLabel(fileName: String): String {
        val dot = fileName.lastIndexOf('.')
        if (dot <= 0 || dot == fileName.length - 1) return "TEXT"
        return fileName.substring(dot + 1).uppercase(Locale.US)
    }

    /** Start offset of every line in [text] (lines are split on `\n`). Always at least one. */
    fun lineStarts(text: String): IntArray {
        var count = 1
        for (ch in text) if (ch == '\n') count++
        val starts = IntArray(count)
        var line = 1
        for (i in text.indices) {
            if (text[i] == '\n') starts[line++] = i + 1
        }
        return starts
    }

    /** The zero-based line that contains [offset], given [lineStarts] from [lineStarts]. */
    fun lineOf(lineStarts: IntArray, offset: Int): Int {
        var lo = 0
        var hi = lineStarts.size - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (lineStarts[mid] <= offset) lo = mid else hi = mid - 1
        }
        return lo
    }

}
