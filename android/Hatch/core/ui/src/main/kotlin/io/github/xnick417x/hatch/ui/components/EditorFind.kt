package io.github.xnick417x.hatch.ui.components

import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

// Find stops counting here, so a one-letter search stays quick.
const val MAX_MATCHES = 100_000

// A pattern that takes longer than this is given up.
private const val SEARCH_LIMIT_MS = 10_000L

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
fun findRanges(text: CharSequence, re: Regex, limit: Int = MAX_MATCHES, stopped: () -> Boolean = { false }): List<IntRange> =
    re.findAll(text).takeWhile { !stopped() }.filter { it.range.last >= it.range.first }.take(limit).map { it.range }.toList()

fun findInLines(lines: List<String>, re: Regex, limit: Int = MAX_MATCHES, stopped: () -> Boolean = { false }): List<LineMatch> {
    val out = ArrayList<LineMatch>()
    for (i in lines.indices) {
        if (stopped()) break
        for (r in findRanges(lines[i], re, limit - out.size)) out += LineMatch(i, r.first, r.last + 1)
        if (out.size >= limit) break
    }
    return out
}

// What a search found, and what it searched, so an old answer isn't used on newer text.
class Found(
    val pattern: Regex? = null,
    val text: String? = null,
    val edits: Int = -1,
    val ranges: List<IntRange> = emptyList(),
    val lines: List<LineMatch> = emptyList(),
    val failed: Boolean = false,
) {
    // The matches of each line, for drawing them.
    val byLine: Map<Int, List<IntRange>> = lines.groupBy({ it.line }, { it.start until it.end })
}

// Runs a search on its own thread, as one slow match can't be stopped; null when it failed or took too long.
suspend fun <T : Any> searchAside(limitMs: Long = SEARCH_LIMIT_MS, run: (stopped: () -> Boolean) -> T): T? {
    val stop = AtomicBoolean()
    val answer = CompletableDeferred<T?>()
    thread(isDaemon = true, name = "hatch-find", priority = Thread.MIN_PRIORITY) {
        // A pattern can run out of stack, which is an Error.
        answer.complete(runCatching { run(stop::get) }.getOrNull())
    }
    return try {
        withTimeoutOrNull(limitMs) { answer.await() }
    } finally {
        stop.set(true)
    }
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

// Every line with its matches replaced, and how many there were.
fun replaceInLines(lines: List<String>, re: Regex, with: String, stopped: () -> Boolean = { false }): Pair<List<String>, Int> {
    var n = 0
    val out = lines.map { line ->
        if (stopped()) return lines to 0
        val (text, k) = replaceAllIn(line, re, with)
        n += k
        if (k > 0) text else line
    }
    return out to n
}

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
