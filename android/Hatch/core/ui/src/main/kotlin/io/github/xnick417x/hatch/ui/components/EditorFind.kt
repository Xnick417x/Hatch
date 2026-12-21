package io.github.xnick417x.hatch.ui.components

// Find stops counting here, so a one-letter search stays quick.
const val MAX_MATCHES = 100_000

// What Find looks for: plain text or a pattern, any case or exact.
data class FindQuery(
    val text: String,
    val matchCase: Boolean = false,
    val wholeWord: Boolean = false,
    val regex: Boolean = false,
) {
    // Null when empty or not a valid pattern.
    val pattern: Regex? by lazy {
        if (text.isEmpty()) return@lazy null
        val body = if (regex) text else Regex.escape(text)
        val word = if (wholeWord) "(?<![\\p{L}\\p{N}_])(?:$body)(?![\\p{L}\\p{N}_])" else body
        val options = if (matchCase) setOf(RegexOption.MULTILINE) else setOf(RegexOption.MULTILINE, RegexOption.IGNORE_CASE)
        runCatching { Regex(word, options) }.getOrNull()
    }

    val invalid: Boolean get() = text.isNotEmpty() && pattern == null

    // Plain replacements are taken as they are; patterns may use $1.
    fun replacement(with: String): String = if (regex) with else Regex.escapeReplacement(with)
}

// A match in line mode: its line and columns.
data class LineMatch(val line: Int, val start: Int, val end: Int)

// Non-empty matches only, so a pattern like ^ can't loop on nothing.
fun findRanges(text: CharSequence, re: Regex, limit: Int = MAX_MATCHES): List<IntRange> =
    re.findAll(text).filter { it.range.last >= it.range.first }.take(limit).map { it.range }.toList()

fun findInLines(lines: List<String>, re: Regex, limit: Int = MAX_MATCHES): List<LineMatch> {
    val out = ArrayList<LineMatch>()
    for (i in lines.indices) {
        for (r in findRanges(lines[i], re, limit - out.size)) out += LineMatch(i, r.first, r.last + 1)
        if (out.size >= limit) break
    }
    return out
}

// Replaces the match at start; null if nothing matches there any more.
fun replaceAt(text: String, start: Int, re: Regex, with: String): Pair<String, Int>? = runCatching {
    val m = re.toPattern().matcher(text)
    if (!m.find(start) || m.start() != start || m.end() == start) return@runCatching null
    val out = StringBuffer()
    m.appendReplacement(out, with)
    val end = out.length
    out.append(text, m.end(), text.length)
    out.toString() to end
}.getOrNull()

// Every non-empty match replaced; the count is 0 if the replacement is bad.
fun replaceAllIn(text: String, re: Regex, with: String): Pair<String, Int> = runCatching {
    val m = re.toPattern().matcher(text)
    val out = StringBuffer()
    var n = 0
    while (m.find()) {
        if (m.end() == m.start()) continue
        m.appendReplacement(out, with)
        n++
    }
    m.appendTail(out)
    out.toString() to n
}.getOrDefault(text to 0)
