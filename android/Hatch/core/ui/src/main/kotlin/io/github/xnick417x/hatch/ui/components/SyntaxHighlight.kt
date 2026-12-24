package io.github.xnick417x.hatch.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import java.util.Locale

enum class Tok { KEYWORD, STRING, NUMBER, COMMENT, TYPE, TAG, ATTR, KEY, ADDED, REMOVED, HEADING }

data class TokSpan(val start: Int, val end: Int, val kind: Tok)

// What a line ends inside of, so the next line starts there.
object LineState {
    const val NONE = 0
    const val BLOCK = 1
    const val TRIPLE_DOUBLE = 2
    const val TRIPLE_SINGLE = 3
    const val TAG = 4
    const val FENCE = 5
}

private val cLikeWords = setOf(
    "abstract", "as", "async", "await", "break", "case", "catch", "class", "const", "continue", "data", "default",
    "defer", "delete", "do", "else", "enum", "export", "extends", "extern", "false", "final", "finally", "fn",
    "for", "fun", "func", "function", "go", "goto", "if", "impl", "implements", "import", "in", "inline",
    "instanceof", "interface", "internal", "is", "let", "loop", "match", "mod", "mut", "namespace", "new",
    "nil", "null", "object", "open", "operator", "override", "package", "private", "protected", "pub",
    "public", "return", "sealed", "self", "static", "struct", "super", "suspend", "switch", "this", "throw",
    "throws", "trait", "true", "try", "type", "typeof", "undefined", "union", "unsafe", "use", "using",
    "val", "var", "virtual", "void", "volatile", "when", "where", "while", "yield", "int", "long", "short",
    "char", "byte", "float", "double", "boolean", "bool", "string", "unsigned", "signed", "auto", "lateinit",
    "companion", "crate", "dyn", "ref", "echo", "elif", "readonly", "declare", "module", "require",
)

private val hashWords = setOf(
    "and", "as", "assert", "async", "await", "begin", "break", "case", "class", "continue", "def", "del", "do",
    "done", "elif", "else", "elsif", "end", "esac", "except", "export", "false", "fi", "finally", "for", "from",
    "function", "global", "if", "import", "in", "is", "lambda", "local", "module", "nil", "None", "nonlocal",
    "not", "or", "pass", "raise", "readonly", "require", "rescue", "return", "self", "then", "True", "False",
    "true", "try", "unless", "until", "while", "with", "yield", "echo", "exit", "source", "alias", "set",
    "unset", "shift", "trap", "eval", "exec", "let", "declare", "typeset", "match", "foreach", "my", "sub",
    "yes", "no", "on", "off", "null",
)

// Shell words, then everyday commands; ones common in file names are left out.
private val shellWords = setOf(
    "if", "then", "elif", "else", "fi", "for", "in", "do", "done", "while", "until", "case", "esac", "select",
    "function", "return", "break", "continue", "exit", "export", "local", "readonly", "declare", "typeset",
    "set", "unset", "shift", "trap", "eval", "exec", "source", "alias", "unalias", "let", "getopts", "true",
    "false", "echo", "printf", "read", "wait", "sleep", "cd", "pwd", "umask", "command", "which", "basename",
    "dirname", "ls", "cp", "mv", "rm", "mkdir", "rmdir", "ln", "touch", "cat", "head", "tail", "chmod", "chown",
    "chgrp", "stat", "find", "xargs", "grep", "sed", "awk", "cut", "sort", "uniq", "tr", "wc", "tee", "dd", "du",
    "df", "sync", "mount", "umount", "tar", "gzip", "gunzip", "zip", "unzip", "curl", "wget", "ssh", "scp",
    "rsync", "ps", "kill", "killall", "pkill", "su", "sudo", "uname", "date", "sha256sum", "md5sum", "am", "pm",
    "getprop", "setprop", "logcat", "reboot",
)

private val sqlWords = setOf(
    "add", "all", "alter", "and", "as", "asc", "between", "by", "case", "check", "column", "constraint",
    "create", "database", "default", "delete", "desc", "distinct", "drop", "else", "end", "exists", "foreign",
    "from", "group", "having", "if", "in", "index", "inner", "insert", "into", "is", "join", "key", "left",
    "like", "limit", "not", "null", "offset", "on", "or", "order", "outer", "primary", "references", "right",
    "select", "set", "table", "then", "union", "unique", "update", "values", "view", "when", "where", "with",
    "integer", "text", "real", "blob", "varchar", "begin", "commit", "rollback", "trigger", "pragma",
)

private val luaWords = setOf(
    "and", "break", "do", "else", "elseif", "end", "false", "for", "function", "goto", "if", "in", "local",
    "nil", "not", "or", "repeat", "return", "then", "true", "until", "while",
)

private val dataWords = setOf("true", "false", "null", "yes", "no", "on", "off", "none")

// How one family of languages is coloured.
class Syntax private constructor(
    private val words: Set<String>,
    private val ignoreCase: Boolean = false,
    private val lineComments: List<String> = emptyList(),
    // In shell, # inside a word such as $# is not a comment.
    private val wordComments: Boolean = false,
    private val block: Pair<String, String>? = null,
    private val quotes: String = "\"'",
    private val triple: Boolean = false,
    private val types: Boolean = false,
    private val keys: Boolean = false,
    private val jsonKeys: Boolean = false,
    private val sections: Boolean = false,
    private val kind: Kind = Kind.CODE,
) {
    private enum class Kind { CODE, MARKUP, DIFF, MARKDOWN, LOG }

    // True when a line's colours can depend on the lines above it.
    val carries: Boolean get() = block != null || triple || kind == Kind.MARKUP || kind == Kind.MARKDOWN

    // Spans for one line, and the state the next line starts in.
    fun line(text: String, state: Int): Pair<List<TokSpan>, Int> {
        val out = ArrayList<TokSpan>()
        val next = when (kind) {
            Kind.CODE -> code(text, state, out)
            Kind.MARKUP -> markup(text, state, out)
            Kind.DIFF -> diff(text, out)
            Kind.MARKDOWN -> markdown(text, state, out)
            Kind.LOG -> log(text, out)
        }
        return out to next
    }

    // The state each line starts in.
    fun states(lines: List<String>): IntArray {
        val out = IntArray(lines.size)
        var state = LineState.NONE
        for (i in lines.indices) {
            out[i] = state
            state = if (carries) line(lines[i], state).second else LineState.NONE
        }
        return out
    }

    private fun code(s: String, start: Int, out: MutableList<TokSpan>): Int {
        var i = 0
        var state = start
        val n = s.length
        if (sections && state == LineState.NONE) {
            val t = s.trimStart()
            if (t.startsWith("[") && t.trimEnd().endsWith("]")) {
                out += TokSpan(n - t.length, n, Tok.HEADING)
                return LineState.NONE
            }
        }
        if (keys && state == LineState.NONE) i = key(s, out)
        while (i < n) {
            when (state) {
                LineState.BLOCK -> {
                    val close = block!!.second
                    val end = s.indexOf(close, i)
                    if (end < 0) {
                        out += TokSpan(i, n, Tok.COMMENT)
                        return state
                    }
                    out += TokSpan(i, end + close.length, Tok.COMMENT)
                    i = end + close.length
                    state = LineState.NONE
                    continue
                }
                LineState.TRIPLE_DOUBLE, LineState.TRIPLE_SINGLE -> {
                    val close = if (state == LineState.TRIPLE_DOUBLE) "\"\"\"" else "'''"
                    val end = s.indexOf(close, i)
                    if (end < 0) {
                        out += TokSpan(i, n, Tok.STRING)
                        return state
                    }
                    out += TokSpan(i, end + 3, Tok.STRING)
                    i = end + 3
                    state = LineState.NONE
                    continue
                }
            }
            val c = s[i]
            if (lineComments.any { startsAt(s, i, it) } && (!wordComments || i == 0 || s[i - 1].isWhitespace() || s[i - 1] in ";&|()")) {
                out += TokSpan(i, n, Tok.COMMENT)
                return LineState.NONE
            }
            val b = block
            if (b != null && startsAt(s, i, b.first)) {
                val end = s.indexOf(b.second, i + b.first.length)
                if (end < 0) {
                    out += TokSpan(i, n, Tok.COMMENT)
                    return LineState.BLOCK
                }
                out += TokSpan(i, end + b.second.length, Tok.COMMENT)
                i = end + b.second.length
                continue
            }
            if (triple && (startsAt(s, i, "\"\"\"") || startsAt(s, i, "'''"))) {
                state = if (c == '"') LineState.TRIPLE_DOUBLE else LineState.TRIPLE_SINGLE
                val end = s.indexOf(s.substring(i, i + 3), i + 3)
                if (end < 0) {
                    out += TokSpan(i, n, Tok.STRING)
                    return state
                }
                out += TokSpan(i, end + 3, Tok.STRING)
                i = end + 3
                state = LineState.NONE
                continue
            }
            if (c in quotes) {
                val end = closeQuote(s, i)
                var after = end
                while (after < n && s[after].isWhitespace()) after++
                val isKey = jsonKeys && after < n && s[after] == ':'
                out += TokSpan(i, end, if (isKey) Tok.KEY else Tok.STRING)
                i = end
                continue
            }
            if (c.isDigit() && (i == 0 || !isWord(s[i - 1]))) {
                var j = i + 1
                while (j < n && (s[j].isLetterOrDigit() || s[j] == '.' || s[j] == '_')) j++
                out += TokSpan(i, j, Tok.NUMBER)
                i = j
                continue
            }
            if (isWord(c) && !c.isDigit()) {
                var j = i + 1
                while (j < n && isWord(s[j])) j++
                val word = s.substring(i, j)
                val probe = if (ignoreCase) word.lowercase(Locale.ROOT) else word
                when {
                    probe in words -> out += TokSpan(i, j, Tok.KEYWORD)
                    types && c.isUpperCase() -> out += TokSpan(i, j, Tok.TYPE)
                    (c == '@' || c == '$') && j > i + 1 -> out += TokSpan(i, j, Tok.ATTR)
                }
                i = j
                continue
            }
            i++
        }
        return state
    }

    // A "name =" or "name:" at the start of a line; returns where it ends.
    private fun key(s: String, out: MutableList<TokSpan>): Int {
        var i = 0
        while (i < s.length && s[i].isWhitespace()) i++
        if (i + 1 < s.length && s[i] == '-' && s[i + 1] == ' ') i += 2
        val from = i
        while (i < s.length && s[i] != '=' && s[i] != ':' && s[i] != '#' && s[i] != ';' && s[i] != '"' && s[i] != '\'') i++
        if (i >= s.length || i == from || (s[i] != '=' && s[i] != ':')) return 0
        val end = s.substring(from, i).trimEnd().length + from
        if (end == from) return 0
        out += TokSpan(from, end, Tok.KEY)
        return i
    }

    private fun markup(s: String, start: Int, out: MutableList<TokSpan>): Int {
        var i = 0
        var state = start
        val n = s.length
        while (i < n) {
            if (state == LineState.BLOCK) {
                val end = s.indexOf("-->", i)
                if (end < 0) {
                    out += TokSpan(i, n, Tok.COMMENT)
                    return state
                }
                out += TokSpan(i, end + 3, Tok.COMMENT)
                i = end + 3
                state = LineState.NONE
                continue
            }
            if (state == LineState.TAG) {
                val c = s[i]
                when {
                    c == '>' || startsAt(s, i, "/>") || startsAt(s, i, "?>") -> {
                        val len = if (c == '>') 1 else 2
                        out += TokSpan(i, i + len, Tok.TAG)
                        i += len
                        state = LineState.NONE
                    }
                    c == '"' || c == '\'' -> {
                        val end = closeQuote(s, i, escapes = false)
                        out += TokSpan(i, end, Tok.STRING)
                        i = end
                    }
                    isWord(c) || c == '-' || c == ':' -> {
                        var j = i + 1
                        while (j < n && (isWord(s[j]) || s[j] == '-' || s[j] == ':' || s[j] == '.')) j++
                        out += TokSpan(i, j, Tok.ATTR)
                        i = j
                    }
                    else -> i++
                }
                continue
            }
            if (startsAt(s, i, "<!--")) {
                state = LineState.BLOCK
                out += TokSpan(i, i + 4, Tok.COMMENT)
                i += 4
                continue
            }
            if (s[i] == '<' && i + 1 < n && (s[i + 1].isLetter() || s[i + 1] in "/!?")) {
                var j = i + 1
                while (j < n && (isWord(s[j]) || s[j] in "/!?-:.")) j++
                out += TokSpan(i, j, Tok.TAG)
                i = j
                state = LineState.TAG
                continue
            }
            if (s[i] == '&') {
                val end = s.indexOf(';', i)
                if (end in (i + 2)..(i + 10)) {
                    out += TokSpan(i, end + 1, Tok.NUMBER)
                    i = end + 1
                    continue
                }
            }
            i++
        }
        return state
    }

    private fun diff(s: String, out: MutableList<TokSpan>): Int {
        val kind = when {
            s.startsWith("+++") || s.startsWith("---") || s.startsWith("diff ") || s.startsWith("index ") -> Tok.KEYWORD
            s.startsWith("@@") -> Tok.HEADING
            s.startsWith("+") -> Tok.ADDED
            s.startsWith("-") -> Tok.REMOVED
            else -> null
        }
        if (kind != null && s.isNotEmpty()) out += TokSpan(0, s.length, kind)
        return LineState.NONE
    }

    private fun markdown(s: String, start: Int, out: MutableList<TokSpan>): Int {
        val t = s.trimStart()
        if (t.startsWith("```") || t.startsWith("~~~")) {
            out += TokSpan(0, s.length, Tok.STRING)
            return if (start == LineState.FENCE) LineState.NONE else LineState.FENCE
        }
        if (start == LineState.FENCE) {
            if (s.isNotEmpty()) out += TokSpan(0, s.length, Tok.STRING)
            return LineState.FENCE
        }
        val lead = s.length - t.length
        when {
            t.startsWith("#") -> {
                out += TokSpan(lead, s.length, Tok.HEADING)
                return LineState.NONE
            }
            t.startsWith(">") -> {
                out += TokSpan(lead, s.length, Tok.COMMENT)
                return LineState.NONE
            }
            t.startsWith("- ") || t.startsWith("* ") || t.startsWith("+ ") -> out += TokSpan(lead, lead + 1, Tok.KEYWORD)
            else -> {
                val dot = t.indexOf(". ")
                if (dot in 1..3 && t.substring(0, dot).all { it.isDigit() }) out += TokSpan(lead, lead + dot + 1, Tok.KEYWORD)
            }
        }
        var i = 0
        while (i < s.length) {
            if (s[i] == '`') {
                val end = s.indexOf('`', i + 1)
                if (end < 0) break
                out += TokSpan(i, end + 1, Tok.STRING)
                i = end + 1
                continue
            }
            if (s[i] == '[') {
                val mid = s.indexOf("](", i)
                val end = if (mid > 0) s.indexOf(')', mid) else -1
                if (end > 0) {
                    out += TokSpan(i, end + 1, Tok.ATTR)
                    i = end + 1
                    continue
                }
            }
            i++
        }
        return LineState.NONE
    }

    private fun log(s: String, out: MutableList<TokSpan>): Int {
        var i = 0
        val n = s.length
        while (i < n) {
            val c = s[i]
            if (c.isDigit() && (i == 0 || !s[i - 1].isLetter())) {
                var j = i + 1
                while (j < n && (s[j].isDigit() || s[j] in ":.-/,T")) j++
                out += TokSpan(i, j, Tok.NUMBER)
                i = j
                continue
            }
            if (c.isLetter()) {
                var j = i + 1
                while (j < n && (s[j].isLetter())) j++
                val kind = when (s.substring(i, j).uppercase(Locale.ROOT)) {
                    "ERROR", "FATAL", "FAILED", "FAILURE", "EXCEPTION", "CRASH", "E" -> Tok.REMOVED
                    "WARN", "WARNING", "W" -> Tok.HEADING
                    "INFO", "DEBUG", "TRACE", "VERBOSE", "I", "D", "V" -> Tok.KEYWORD
                    else -> null
                }
                // One-letter levels count only as Android's "E/" or " E " style.
                val single = j - i == 1
                val alone = (j == n || s[j] == '/' || s[j] == ' ') && (i == 0 || s[i - 1] == ' ')
                if (kind != null && (!single || alone)) out += TokSpan(i, j, kind)
                i = j
                continue
            }
            if (c == '"') {
                val end = closeQuote(s, i)
                out += TokSpan(i, end, Tok.STRING)
                i = end
                continue
            }
            i++
        }
        return LineState.NONE
    }

    private fun closeQuote(s: String, from: Int, escapes: Boolean = true): Int {
        val q = s[from]
        var j = from + 1
        while (j < s.length) {
            if (escapes && s[j] == '\\') {
                j += 2
                continue
            }
            if (s[j] == q) return j + 1
            j++
        }
        return s.length
    }

    companion object {
        private fun isWord(c: Char): Boolean = c.isLetterOrDigit() || c == '_' || c == '@' || c == '$'

        private fun startsAt(s: String, i: Int, what: String): Boolean = s.startsWith(what, i)

        private val C_LIKE = Syntax(cLikeWords, lineComments = listOf("//"), block = "/*" to "*/", quotes = "\"'`", triple = true, types = true)
        private val CSS = Syntax(emptySet(), block = "/*" to "*/")
        private val SCSS = Syntax(emptySet(), lineComments = listOf("//"), block = "/*" to "*/")
        private val JSON = Syntax(dataWords, lineComments = listOf("//"), block = "/*" to "*/", quotes = "\"", jsonKeys = true)
        private val HASH = Syntax(hashWords, lineComments = listOf("#"), triple = true)
        private val SHELL = Syntax(shellWords, lineComments = listOf("#"), wordComments = true)
        private val DATA = Syntax(dataWords, ignoreCase = true, lineComments = listOf("#"), keys = true, sections = true)
        private val INI = Syntax(dataWords, ignoreCase = true, lineComments = listOf(";", "#"), keys = true, sections = true)
        private val SQL = Syntax(sqlWords, ignoreCase = true, lineComments = listOf("--"), block = "/*" to "*/")
        private val LUA = Syntax(luaWords, lineComments = listOf("--"))
        private val MARKUP = Syntax(emptySet(), kind = Kind.MARKUP)
        private val DIFF = Syntax(emptySet(), kind = Kind.DIFF)
        private val MARKDOWN = Syntax(emptySet(), kind = Kind.MARKDOWN)
        private val LOG = Syntax(emptySet(), kind = Kind.LOG)

        private val byExtension = buildMap {
            listOf("kt", "kts", "java", "js", "mjs", "cjs", "jsx", "ts", "tsx", "c", "h", "cpp", "hpp", "cc", "cs", "go", "rs", "swift", "dart", "gradle", "scala", "groovy", "php").forEach { put(it, C_LIKE) }
            put("css", CSS)
            listOf("scss", "less").forEach { put(it, SCSS) }
            listOf("json", "jsonc", "jsonl").forEach { put(it, JSON) }
            listOf("sh", "bash", "zsh").forEach { put(it, SHELL) }
            listOf("py", "fish", "rb", "pl", "r", "mk", "cmake", "awk", "nix", "ps1").forEach { put(it, HASH) }
            listOf("yaml", "yml", "toml", "conf", "config", "properties", "prop", "env", "desktop", "editorconfig", "gitconfig").forEach { put(it, DATA) }
            listOf("ini", "inf", "reg", "cfg").forEach { put(it, INI) }
            put("sql", SQL)
            put("lua", LUA)
            listOf("xml", "html", "htm", "xhtml", "svg", "plist", "iml", "xaml", "vue").forEach { put(it, MARKUP) }
            listOf("diff", "patch").forEach { put(it, DIFF) }
            listOf("md", "markdown").forEach { put(it, MARKDOWN) }
            put("log", LOG)
        }

        private val byName = mapOf(
            "makefile" to HASH, "dockerfile" to HASH, ".bashrc" to SHELL, ".zshrc" to SHELL, ".profile" to SHELL,
            ".bash_profile" to SHELL, ".gitignore" to HASH, ".gitattributes" to HASH, ".env" to DATA,
            ".editorconfig" to DATA, ".gitconfig" to DATA, ".tmux.conf" to HASH, "cmakelists.txt" to HASH,
        )

        // Null for plain text, which has nothing to colour.
        fun forName(name: String): Syntax? {
            val lower = name.lowercase(Locale.ROOT)
            return byName[lower] ?: byExtension[lower.substringAfterLast('.', "")]
        }
    }
}

// The colour of each kind, from the app's theme.
@Composable
fun rememberSyntaxStyles(): Map<Tok, SpanStyle> {
    val c = MaterialTheme.colorScheme
    return remember(c) {
        mapOf(
            Tok.KEYWORD to SpanStyle(color = c.primary, fontWeight = FontWeight.SemiBold),
            Tok.STRING to SpanStyle(color = c.tertiary),
            Tok.NUMBER to SpanStyle(color = c.secondary),
            Tok.COMMENT to SpanStyle(color = c.outline, fontStyle = FontStyle.Italic),
            Tok.TYPE to SpanStyle(color = c.secondary, fontWeight = FontWeight.Medium),
            Tok.TAG to SpanStyle(color = c.primary),
            Tok.ATTR to SpanStyle(color = c.secondary),
            Tok.KEY to SpanStyle(color = c.primary),
            Tok.ADDED to SpanStyle(color = c.tertiary, background = c.tertiaryContainer.copy(alpha = 0.35f)),
            Tok.REMOVED to SpanStyle(color = c.error, background = c.errorContainer.copy(alpha = 0.35f)),
            Tok.HEADING to SpanStyle(color = c.primary, fontWeight = FontWeight.Bold),
        )
    }
}

// A line with its colours, found words marked, and the current match stronger.
fun styledLine(
    text: String,
    spans: List<TokSpan>,
    styles: Map<Tok, SpanStyle>,
    found: List<IntRange>,
    foundStyle: SpanStyle,
    current: IntRange?,
    currentStyle: SpanStyle,
): AnnotatedString {
    if (spans.isEmpty() && found.isEmpty() && current == null) return AnnotatedString(text)
    val b = AnnotatedString.Builder(text)
    for (s in spans) {
        val end = s.end.coerceAtMost(text.length)
        if (s.start < end) b.addStyle(styles.getValue(s.kind), s.start, end)
    }
    for (r in found) if (r.first < text.length) b.addStyle(foundStyle, r.first, (r.last + 1).coerceAtMost(text.length))
    if (current != null && current.first < text.length) b.addStyle(currentStyle, current.first, (current.last + 1).coerceAtMost(text.length))
    return b.toAnnotatedString()
}
