package com.tml.pockethoster.ui.screens

/** The action chips of the Files selection bar, in the order they are shown. */
enum class SelectionChip {
    COPY,
    CUT,
    MOVE,
    ZIP,
    EXPORT,
    RENAME,
    DELETE,
}

/**
 * Which selection chips can be pressed. Every chip is always shown; with nothing selected all of
 * them are greyed out. Pure, so it is unit-tested.
 */
object FilesSelectionChips {
    /** Every chip, always shown in selection mode (never hidden). */
    val shown: List<SelectionChip> = SelectionChip.entries

    /**
     * [count] selected items; [canRemove]: every selected item may be moved or deleted (none is
     * protected); [singleRenamable]: exactly one item is selected and it may be renamed.
     */
    fun enabled(
        chip: SelectionChip,
        count: Int,
        canRemove: Boolean,
        singleRenamable: Boolean,
        busy: Boolean = false,
    ): Boolean {
        if (busy || count <= 0) return false
        return when (chip) {
            SelectionChip.COPY, SelectionChip.ZIP, SelectionChip.EXPORT -> true
            SelectionChip.CUT, SelectionChip.MOVE, SelectionChip.DELETE -> canRemove
            SelectionChip.RENAME -> count == 1 && singleRenamable
        }
    }
}

/** Where tapping a breadcrumb segment goes. */
sealed class BreadcrumbTarget {
    /** "Home": back to the list of servers. */
    data object ServerList : BreadcrumbTarget()

    /** A folder of the open server, as its server-relative depth (0 is the server's own folder). */
    data class Folder(val depth: Int) : BreadcrumbTarget()

    /** The segment for the folder already shown: nothing to do. */
    data object Current : BreadcrumbTarget()
}

object Breadcrumb {
    /**
     * [index] of the tapped segment in "Home › server › folder…", where [segmentCount] counts
     * every segment including "Home". The last segment is the folder already shown.
     */
    fun target(index: Int, segmentCount: Int): BreadcrumbTarget = when {
        index < 0 || index >= segmentCount - 1 -> BreadcrumbTarget.Current
        index == 0 -> BreadcrumbTarget.ServerList
        else -> BreadcrumbTarget.Folder(index - 1)
    }
}
