package io.github.xnick417x.hatch.ui.components

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorToolsTest {
    @Test
    fun findIgnoresCaseUnlessAskedAndTakesTextLiterally() {
        val text = "a.b A.B axb"
        assertEquals(listOf(0..2, 4..6), findRanges(text, FindQuery("a.b").pattern!!))
        assertEquals(listOf(0..2), findRanges(text, FindQuery("a.b", matchCase = true).pattern!!))
        assertEquals(listOf(0..2, 4..6, 8..10), findRanges(text, FindQuery("a.b", regex = true).pattern!!))
    }

    @Test
    fun wholeWordSkipsPartsOfWords() {
        val re = FindQuery("cat", wholeWord = true).pattern!!
        assertEquals(listOf(0..2, 13..15), findRanges("cat concat_x cat", re))
    }

    @Test
    fun badOrEmptyPatternsFindNothing() {
        assertTrue(FindQuery("(", regex = true).invalid)
        assertNull(FindQuery("").pattern)
        assertFalse(FindQuery("(").invalid)
        assertEquals(emptyList<IntRange>(), findRanges("abc", FindQuery("^", regex = true).pattern!!))
    }

    @Test
    fun linesReportEachMatchWithItsColumns() {
        val re = FindQuery("ab").pattern!!
        assertEquals(listOf(LineMatch(0, 0, 2), LineMatch(0, 3, 5), LineMatch(2, 1, 3)), findInLines(listOf("ab ab", "x", "-AB"), re))
    }

    @Test
    fun replaceOneAndAllKeepPlainTextAndUseGroupsInPatterns() {
        val plain = FindQuery("$1")
        assertEquals("x" to 1, replaceAt("$1", 0, plain.pattern!!, plain.replacement("x")))
        val groups = FindQuery("(\\w+)@(\\w+)", regex = true)
        assertEquals("b at a, d at c" to 2, replaceAllIn("a@b, c@d", groups.pattern!!, groups.replacement("$2 at $1")))
        assertNull(replaceAt("abc", 1, FindQuery("a").pattern!!, "x"))
    }

    @Test
    fun anchorsWorkPerLine() {
        val q = FindQuery("^#", regex = true)
        assertEquals("// a\n// b" to 2, replaceAllIn("# a\n# b", q.pattern!!, q.replacement("//")))
    }

    @Test
    fun typingInOnePlaceIsOneUndoStep() {
        var now = 0L
        val h = EditHistory<String>(weigh = { it.length }, budget = 1_000, clock = { now })
        h.before("t") { "" }
        now += 100
        h.before("t") { "a" }
        now += 100
        h.before(null) { "ab" }
        assertEquals("ab", h.undo("ab\n"))
        assertEquals("", h.undo("ab"))
        assertNull(h.undo(""))
        assertEquals("ab", h.redo(""))
        assertTrue(h.canRedo)
        h.before("t") { "ab" }
        assertFalse(h.canRedo)
    }

    @Test
    fun aPauseStartsANewUndoStep() {
        var now = 0L
        val h = EditHistory<String>(weigh = { it.length }, budget = 1_000, clock = { now })
        h.before("t") { "" }
        now += 5_000
        h.before("t") { "a" }
        assertEquals("a", h.undo("ab"))
        assertEquals("", h.undo("a"))
    }

    @Test
    fun oldStepsGoWhenTheBudgetRunsOut() {
        val h = EditHistory<String>(weigh = { it.length }, budget = 10)
        listOf("aaaa", "bbbb", "cccc").forEach { s -> h.before(null) { s } }
        assertEquals("cccc", h.undo("dddd"))
        assertEquals("bbbb", h.undo("cccc"))
        assertNull(h.undo("bbbb"))
    }

    @Test
    fun lineStateUndoesJoinsAndReturnsToTheSavedVersion() {
        val st = LineEditorState("one\ntwo")
        val saved = st.version
        st.activate(1, 0)
        st.onField(1, st.field.copy(text = "two", selection = androidx.compose.ui.text.TextRange(0)))
        st.onField(1, st.field.copy(text = "\u200B", selection = androidx.compose.ui.text.TextRange(1)))
        assertEquals(listOf("onetwo"), st.doc.lines)
        assertTrue(st.version != saved)
        st.undo()
        assertEquals(listOf("one", "two"), st.doc.lines)
        assertEquals(saved, st.version)
        st.redo()
        assertEquals(listOf("onetwo"), st.doc.lines)
    }

    @Test
    fun lineStateReplacesAndKeepsCrLf() {
        val st = LineEditorState("a1\r\nb1\r\na2")
        val q = FindQuery("\\d", regex = true)
        val (out, n) = replaceInLines(st.doc.lines.toList(), q.pattern!!, q.replacement("#"))
        assertEquals(3, n)
        st.setReplaced(out)
        assertEquals("a#\r\nb#\r\na#", st.doc.text())
        st.setEnding("\n")
        assertEquals("a#\nb#\na#", st.doc.text())
        st.undo()
        assertEquals("a#\r\nb#\r\na#", st.doc.text())
    }

    @Test
    fun codeIsColouredAndBlockCommentsCarryOver() {
        val kt = Syntax.forName("Main.kt")!!
        val lines = listOf("val s = \"x\" // hi", "/* start", "still */ fun f() = 42")
        val states = kt.states(lines)
        assertEquals(listOf(LineState.NONE, LineState.NONE, LineState.BLOCK), states.toList())
        val (first, _) = kt.line(lines[0], states[0])
        assertEquals(listOf(TokSpan(0, 3, Tok.KEYWORD), TokSpan(8, 11, Tok.STRING), TokSpan(12, 17, Tok.COMMENT)), first)
        val (third, end) = kt.line(lines[2], states[2])
        assertEquals(TokSpan(0, 8, Tok.COMMENT), third.first())
        assertTrue(TokSpan(9, 12, Tok.KEYWORD) in third)
        assertTrue(TokSpan(19, 21, Tok.NUMBER) in third)
        assertEquals(LineState.NONE, end)
    }

    @Test
    fun otherLanguagesGetTheirOwnColours() {
        assertNull(Syntax.forName("notes.txt"))
        val json = Syntax.forName("a.json")!!.line("{\"k\": \"v\", \"n\": true}", 0).first
        assertEquals(listOf(TokSpan(1, 4, Tok.KEY), TokSpan(6, 9, Tok.STRING), TokSpan(11, 14, Tok.KEY), TokSpan(16, 20, Tok.KEYWORD)), json)
        val ini = Syntax.forName("a.ini")!!
        assertEquals(listOf(TokSpan(0, 6, Tok.HEADING)), ini.line("[main]", 0).first)
        assertEquals(TokSpan(0, 4, Tok.KEY), ini.line("name = x ; note", 0).first.first())
        val xml = Syntax.forName("a.xml")!!
        val (tag, open) = xml.line("<a href=\"x\"", 0)
        assertEquals(listOf(TokSpan(0, 2, Tok.TAG), TokSpan(3, 7, Tok.ATTR), TokSpan(8, 11, Tok.STRING)), tag)
        assertEquals(LineState.TAG, open)
        assertEquals(TokSpan(0, 1, Tok.ADDED), Syntax.forName("a.diff")!!.line("+", 0).first.single())
        assertEquals(Tok.REMOVED, Syntax.forName("app.log")!!.line("12:00 E/Tag: boom", 0).first[1].kind)
    }

    @Test
    fun shellCommandsAreColouredOnlyInShellFiles() {
        fun words(name: String, line: String) =
            Syntax.forName(name)!!.line(line, 0).first.filter { it.kind == Tok.KEYWORD }.map { line.substring(it.start, it.end) }
        assertEquals(listOf("echo", "sleep", "rm"), words("a.sh", "echo hi; sleep 3; rm x"))
        assertEquals(listOf("cd"), words(".bashrc", "cd dir"))
        assertEquals(listOf("if", "then", "fi"), words("a.bash", "if x; then y; fi"))
        assertEquals(emptyList<String>(), words("a.sh", "def None lambda sleeper"))
        assertEquals(listOf("def"), words("a.py", "def sleep"))
        // Quotes in a row don't open a long string, as they do in Python.
        assertEquals(LineState.NONE, Syntax.forName("a.sh")!!.line("x=\"\"\"", 0).second)
    }

    @Test
    fun aHashInsideAShellWordIsNotAComment() {
        fun comment(name: String, line: String) =
            Syntax.forName(name)!!.line(line, 0).first.firstOrNull { it.kind == Tok.COMMENT }?.let { line.substring(it.start, it.end) }
        listOf("if [ \$# -lt 1 ]; then", "n=\${#name}", "p=\${path#/sdcard}", "echo a#b").forEach { assertNull(it, comment("a.sh", it)) }
        listOf("# top", "echo hi # end", "exit;# end", "(x)# end").forEach { assertEquals(it.substring(it.indexOf('#')), comment("a.sh", it)) }
        assertEquals("#!/bin/sh", comment("a.sh", "#!/bin/sh"))
        assertEquals("#b", comment("a.py", "a#b"))
    }

    @Test
    fun documentFactsCountWordsBytesAndBreaks() {
        val doc = LineText.of("héllo world\r\nok\r\n")
        val f = docFacts(doc.lines, doc.ending)
        assertEquals(DocFacts(lines = 3, chars = 17, words = 3, longest = 11, bytes = 18, crlf = 2, lf = 0), f)
        val mixed = LineText.of("a\r\nb\nc")
        assertEquals(1 to 1, docFacts(mixed.lines, mixed.ending).let { it.crlf to it.lf })
    }

    @Test
    fun offsetsAndLinesMatch() {
        val text = "ab\ncd\n\nef"
        assertEquals(3, offsetOfLine(text, 1))
        assertEquals(7, offsetOfLine(text, 3))
        assertEquals(text.length, offsetOfLine(text, 9))
        assertEquals(2, lineOfOffset(text, 6))
        assertEquals(1 to 1, cursorOf(text, 4))
    }

    @Test
    fun recentEntriesRoundTrip() {
        val entries = listOf(EditorRecents.Entry("/a/b c.txt", 12), EditorRecents.Entry("/x\ty.md", 0))
        assertEquals(entries, EditorRecents.decode(EditorRecents.encode(entries)))
        assertEquals(emptyList<EditorRecents.Entry>(), EditorRecents.decode(""))
    }

    @Test
    fun byteOrderMarksAreFoundAndWrittenBack() {
        val le = encodeText("hi", Charsets.UTF_16LE, bom = true)
        assertEquals(listOf(0xFF, 0xFE, 'h'.code, 0, 'i'.code, 0), le.map { it.toInt() and 0xFF })
        assertEquals(Charsets.UTF_16LE to 2, bomOf(le, le.size))
        val utf8 = encodeText("é", Charsets.UTF_8, bom = true)
        assertEquals(Charsets.UTF_8 to 3, bomOf(utf8, utf8.size))
        assertNull(bomOf("ab".toByteArray(), 2))
    }

    @Test
    fun bytesThatDoNotFitTheEncodingAreNoticed() {
        val latin = "café".toByteArray(Charsets.ISO_8859_1)
        assertFalse(isTextIn(Charsets.UTF_8, latin, 0, latin.size))
        assertTrue(isTextIn(Charsets.ISO_8859_1, latin, 0, latin.size))
        val marked = encodeText("é", Charsets.UTF_8, bom = true) + 0xE9.toByte()
        assertFalse(isTextIn(Charsets.UTF_8, marked, 3, marked.size - 3))
        assertFalse(isTextIn(Charsets.UTF_16LE, "abc".toByteArray(), 0, 3))
    }

    @Test
    fun aCharacterTheEncodingLacksIsRefused() {
        val latin = java.nio.charset.Charset.forName("ISO-8859-1")
        assertEquals(listOf(0x63, 0xE9), encodeText("cé", latin, bom = false).map { it.toInt() and 0xFF })
        val refused = runCatching { encodeText("日本", latin, bom = false) }.exceptionOrNull()
        assertTrue(refused is java.nio.charset.CharacterCodingException)
    }

    @Test
    fun symbolsTypeAtTheCursorAndArrowsCrossLines() {
        val st = LineEditorState("ab\ncd")
        st.activate(0, 1)
        st.insert("{")
        assertEquals("a{b", st.doc.lines[0])
        st.step(forward = true)
        st.step(forward = true)
        assertEquals(1 to 0, st.cursor())
        st.step(forward = false)
        assertEquals(0 to 3, st.cursor())
    }

    @Test
    fun `a pattern that never ends or runs out of stack is given up`() = runBlocking {
        val slow = FindQuery("(x+x+)+\\1y", regex = true).pattern!!
        val began = System.nanoTime()
        assertNull(searchAside(limitMs = 300) { findRanges("x".repeat(60), slow, stopped = it) })
        assertTrue((System.nanoTime() - began) / 1_000_000 < 5_000)
        val deep = FindQuery("(a|b)*c", regex = true).pattern!!
        assertNull(searchAside { findRanges("ab".repeat(500_000), deep, stopped = it) })
        assertEquals(listOf(0..0), searchAside { findRanges("a", FindQuery("a").pattern!!, stopped = it) })
    }

    @Test
    fun `arrows step over a whole emoji and on to the next line`() {
        val st = LineEditorState("a\uD83D\uDE00e\u0301b\nc")
        st.activate(0, 0)
        val columns = List(5) { st.step(forward = true); st.cursor() }
        assertEquals(listOf(0 to 1, 0 to 3, 0 to 5, 0 to 6, 1 to 0), columns)
        val back = List(6) { st.step(forward = false); st.cursor() }
        assertEquals(listOf(0 to 6, 0 to 5, 0 to 3, 0 to 1, 0 to 0, 0 to 0), back)
    }
}
