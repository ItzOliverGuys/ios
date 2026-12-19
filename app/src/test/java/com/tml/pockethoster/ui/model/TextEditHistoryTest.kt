package com.tml.pockethoster.ui.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TextEditHistoryTest {
    @Test
    fun typingWithinTheWindowIsOneStep() {
        val history = TextEditHistory("")
        history.record("a", 0)
        history.record("ab", 100)
        history.record("abc", 200)
        assertEquals("", history.undo())
        assertFalse(history.canUndo)
        assertEquals("abc", history.redo())
        assertNull(history.redo())
    }

    @Test
    fun pausesAndLineBreaksStartNewSteps() {
        val history = TextEditHistory("")
        history.record("a", 0)
        history.record("ab", 5_000)
        history.record("ab\n", 5_100)
        assertEquals("ab", history.undo())
        assertEquals("a", history.undo())
        assertEquals("", history.undo())
        assertNull(history.undo())
    }

    @Test
    fun newEditClearsRedo() {
        val history = TextEditHistory("x")
        history.record("xy", 0)
        history.undo()
        assertTrue(history.canRedo)
        history.record("xz", 10_000)
        assertFalse(history.canRedo)
    }

    @Test
    fun historyIsBounded() {
        val history = TextEditHistory("", maxSteps = 3, groupWindowMillis = 0)
        repeat(10) { history.record("v$it", it * 10L) }
        var undos = 0
        while (history.undo() != null) undos++
        assertEquals(3, undos)

        val big = TextEditHistory("", maxTotalChars = 10, groupWindowMillis = 0)
        big.record("12345", 0)
        big.record("1234567890", 1)
        big.record("12345678901", 2)
        var bigUndos = 0
        while (big.undo() != null) bigUndos++
        assertTrue(bigUndos in 1..2)
    }
}
