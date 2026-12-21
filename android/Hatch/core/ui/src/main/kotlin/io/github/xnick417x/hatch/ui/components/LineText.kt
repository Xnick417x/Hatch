package io.github.xnick417x.hatch.ui.components

// A text as lines, saved again with the line ending it was read with.
class LineText(val lines: MutableList<String>, var ending: String) {
    fun text(): String = lines.joinToString(ending)

    // Characters as saved, line endings included.
    fun length(): Long = lines.sumOf { it.length.toLong() } + (lines.size - 1).coerceAtLeast(0).toLong() * ending.length

    // Puts text into line i, breaks making lines; returns the cursor spot.
    fun replace(i: Int, text: String, cursor: Int): Pair<Int, Int> {
        val clean = normalize(text)
        val before = normalize(text.substring(0, cursor.coerceIn(0, text.length)))
        val parts = clean.split('\n')
        lines[i] = parts[0]
        lines.addAll(i + 1, parts.drop(1))
        val breaks = before.count { it == '\n' }
        return (i + breaks) to (before.length - before.lastIndexOf('\n') - 1)
    }

    // Joins line i to the one above it; returns where the two met in that line.
    fun joinWithPrevious(i: Int): Int {
        val column = lines[i - 1].length
        lines[i - 1] = lines[i - 1] + lines[i]
        lines.removeAt(i)
        return column
    }

    // Removes these lines, keeping one empty line if all go.
    fun delete(indices: Collection<Int>) {
        indices.sortedDescending().forEach { lines.removeAt(it) }
        if (lines.isEmpty()) lines.add("")
    }

    fun copy(indices: Collection<Int>): String = indices.sorted().joinToString(ending) { lines[it] }

    // Puts a copy of each line just below it; returns where the copies are.
    fun duplicate(indices: Collection<Int>): Set<Int> {
        val out = HashSet<Int>()
        indices.sorted().forEachIndexed { shift, i ->
            val at = i + shift
            lines.add(at + 1, lines[at])
            out += at + 1
        }
        return out
    }

    // Moves the lines one step; returns their new places, or null at an edge.
    fun move(indices: Collection<Int>, up: Boolean): Set<Int>? {
        val sorted = indices.sorted()
        if (sorted.isEmpty() || (up && sorted.first() == 0) || (!up && sorted.last() == lines.lastIndex)) return null
        for (i in if (up) sorted else sorted.reversed()) {
            val j = if (up) i - 1 else i + 1
            val other = lines[j]
            lines[j] = lines[i]
            lines[i] = other
        }
        return sorted.map { if (up) it - 1 else it + 1 }.toSet()
    }

    // Sorts these lines among their own places, ignoring case.
    fun sort(indices: Collection<Int>) {
        val places = indices.sorted()
        val texts = places.map { lines[it] }.sortedWith(String.CASE_INSENSITIVE_ORDER)
        places.forEachIndexed { k, i -> lines[i] = texts[k] }
    }

    fun setAll(all: List<String>) {
        lines.clear()
        lines.addAll(all)
    }

    // Pasted CR LF becomes one break when the file uses CR LF.
    private fun normalize(s: String): String = if (ending == "\r\n") s.replace("\r\n", "\n") else s

    companion object {
        // CR LF only when every break is CR LF; any stray CR stays in its line.
        fun of(text: String, into: MutableList<String> = ArrayList()): LineText {
            val breaks = text.count { it == '\n' }
            val crlf = breaks > 0 && breaks == countCrlf(text)
            val ending = if (crlf) "\r\n" else "\n"
            into.clear()
            into.addAll(if (crlf) text.split("\r\n") else text.split('\n'))
            return LineText(into, ending)
        }

        private fun countCrlf(text: String): Int {
            var n = 0
            var at = text.indexOf("\r\n")
            while (at >= 0) {
                n++
                at = text.indexOf("\r\n", at + 2)
            }
            return n
        }
    }
}
