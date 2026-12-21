package io.github.xnick417x.hatch.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class LineTextTest {
    @Test
    fun textComesBackExactlyAsRead() {
        for (text in listOf("", "a", "a\nb", "a\nb\n", "a\r\nb\r\n", "a\r\nb\nc", "x\r", "\n\n")) {
            assertEquals(text, LineText.of(text).text())
        }
    }

    @Test
    fun crLfIsKeptWhenEveryBreakUsesIt() {
        val doc = LineText.of("a\r\nb\r\nc")
        assertEquals("\r\n", doc.ending)
        assertEquals(listOf("a", "b", "c"), doc.lines)
        val mixed = LineText.of("a\r\nb\nc")
        assertEquals("\n", mixed.ending)
        assertEquals(listOf("a\r", "b", "c"), mixed.lines)
    }

    @Test
    fun enterSplitsTheLineAndThePasteMakesLines() {
        val doc = LineText.of("hello world\nend")
        assertEquals(1 to 0, doc.replace(0, "hello\n world", 6))
        assertEquals("hello\n world\nend", doc.text())
        assertEquals(3 to 1, doc.replace(1, " one\ntwo\nX", 10))
        assertEquals(listOf("hello", " one", "two", "X", "end"), doc.lines)
    }

    @Test
    fun aPastedCrLfIsOneBreakInACrLfFile() {
        val doc = LineText.of("a\r\nb")
        doc.replace(0, "a1\r\na2", 6)
        assertEquals("a1\r\na2\r\nb", doc.text())
    }

    @Test
    fun backspaceAtTheStartJoinsTheLineAbove() {
        val doc = LineText.of("abc\ndef\nghi")
        assertEquals(3, doc.joinWithPrevious(1))
        assertEquals(listOf("abcdef", "ghi"), doc.lines)
    }

    @Test
    fun pickedLinesAreCopiedInOrderAndDeleted() {
        val doc = LineText.of("1\n2\n3\n4")
        assertEquals("2\n4", doc.copy(setOf(3, 1)))
        doc.delete(setOf(3, 1))
        assertEquals(listOf("1", "3"), doc.lines)
        doc.delete(setOf(0, 1))
        assertEquals(listOf(""), doc.lines)
        assertEquals(0L, doc.length())
    }

    @Test
    fun pickedLinesDuplicateMoveAndSort() {
        val doc = LineText.of("c\na\nb")
        assertEquals(setOf(1, 3), doc.duplicate(setOf(0, 1)))
        assertEquals(listOf("c", "c", "a", "a", "b"), doc.lines)
        assertEquals(null, doc.move(setOf(0), up = true))
        assertEquals(setOf(3, 4), doc.move(setOf(2, 3), up = false))
        assertEquals(listOf("c", "c", "b", "a", "a"), doc.lines)
        doc.sort(setOf(1, 2, 4))
        assertEquals(listOf("c", "a", "b", "a", "c"), doc.lines)
    }
}
