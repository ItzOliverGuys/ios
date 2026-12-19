package com.tml.pockethoster.ui.model

/**
 * Undo and redo for the text editor. Snapshots of the whole text are kept, so typing is
 * grouped: a new step starts only after a pause of [groupWindowMillis] or when a line break is
 * typed. Memory is bounded by [maxSteps] and [maxTotalChars]; the oldest steps go first.
 */
class TextEditHistory(
    initial: String,
    private val maxSteps: Int = 100,
    private val maxTotalChars: Long = 4_000_000L,
    private val groupWindowMillis: Long = 1_000L,
) {
    private val undoStack = ArrayDeque<String>()
    private val redoStack = ArrayDeque<String>()
    private var current: String = initial
    private var lastEditAt: Long? = null

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    /** Records that the text changed from the current text to [text] at [nowMillis]. */
    fun record(text: String, nowMillis: Long) {
        if (text == current) return
        val typedLineBreak = text.length == current.length + 1 && text.count { it == '\n' } > current.count { it == '\n' }
        val last = lastEditAt
        val startsNewStep = undoStack.isEmpty() ||
            last == null ||
            nowMillis - last >= groupWindowMillis ||
            typedLineBreak
        if (startsNewStep) {
            undoStack.addLast(current)
            trim()
        }
        redoStack.clear()
        current = text
        lastEditAt = nowMillis
    }

    /** Returns the text before the last step, or null when there is nothing to undo. */
    fun undo(): String? {
        val previous = undoStack.removeLastOrNull() ?: return null
        redoStack.addLast(current)
        current = previous
        lastEditAt = null
        return previous
    }

    /** Returns the text of the step that was undone last, or null when there is none. */
    fun redo(): String? {
        val next = redoStack.removeLastOrNull() ?: return null
        undoStack.addLast(current)
        current = next
        lastEditAt = null
        return next
    }

    /** Starts over from [text], e.g. after reloading the file. */
    fun reset(text: String) {
        undoStack.clear()
        redoStack.clear()
        current = text
        lastEditAt = null
    }

    private fun trim() {
        while (undoStack.size > maxSteps) undoStack.removeFirst()
        while (undoStack.size > 1 && undoStack.sumOf { it.length.toLong() } > maxTotalChars) {
            undoStack.removeFirst()
        }
    }
}
