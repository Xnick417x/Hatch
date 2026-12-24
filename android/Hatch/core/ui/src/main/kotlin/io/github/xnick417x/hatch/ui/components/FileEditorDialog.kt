package io.github.xnick417x.hatch.ui.components

import android.content.Intent
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardReturn
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.automirrored.outlined.WrapText
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.ControlPointDuplicate
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FindReplace
import androidx.compose.material.icons.outlined.FormatListNumbered
import androidx.compose.material.icons.outlined.FormatSize
import androidx.compose.material.icons.outlined.Highlight
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Preview
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.SaveAs
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.SortByAlpha
import androidx.compose.material.icons.outlined.Tag
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.xnick417x.hatch.files.R as FilesR
import io.github.xnick417x.hatch.files.RootAccess
import io.github.xnick417x.hatch.files.Words
import io.github.xnick417x.hatch.files.extensionOf
import io.github.xnick417x.hatch.ui.R
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Largest file the editor loads, so big logs can't run out memory.
const val MAX_EDITOR_BYTES = 2 * 1024 * 1024

private val htmlExtensions = setOf("html", "htm", "xhtml", "svg")

private val editableTextExtensions = setOf(
    "txt", "ini", "cfg", "conf", "config", "properties", "prop", "json", "jsonc", "jsonl",
    "xml", "yaml", "yml", "toml", "log", "md", "markdown", "csv", "tsv", "srt", "vtt", "lrc",
    "nfo", "rtf", "sh", "bash", "zsh", "fish", "bat", "cmd", "ps1", "py", "kt", "kts", "java",
    "c", "h", "cpp", "hpp", "cc", "rs", "go", "js", "ts", "jsx", "tsx", "css", "scss", "sql",
    "lua", "rb", "php", "dart", "cs", "swift", "gradle", "reg", "inf", "desktop", "plist",
    "rc", "env", "gitignore", "editorconfig", "mk", "cmake", "diff", "patch", "pro", "iml",
    "m3u", "m3u8", "cue", "vcf", "ics", "awk", "sed", "nix",
)

private val editableSpecialNames = setOf(
    ".bashrc", ".zshrc", ".profile", ".bash_profile", ".vimrc", ".tmux.conf", ".gitconfig",
    ".gitignore", ".gitattributes", ".editorconfig", ".env", "makefile", "dockerfile",
    "license", "readme", "changelog", "notice", "authors", "copying",
)

fun isHtmlFile(name: String): Boolean = extensionOf(name) in htmlExtensions

fun isEditableTextFile(name: String): Boolean {
    val lower = name.lowercase(Locale.ROOT)
    if (lower in editableSpecialNames) return true
    return extensionOf(name) in editableTextExtensions
}

fun findMatches(text: String, query: String): List<Int> {
    if (query.isEmpty()) return emptyList()
    val out = mutableListOf<Int>()
    var idx = text.indexOf(query, startIndex = 0, ignoreCase = true)
    while (idx >= 0) {
        out += idx
        idx = text.indexOf(query, startIndex = idx + query.length, ignoreCase = true)
    }
    return out
}

data class EditorLoaded(
    val content: String,
    val totalBytes: Long,
    val truncated: Boolean,
    val writable: Boolean,
    val error: String? = null,
    // Not text in [charset]: read-only, since saving would mangle characters.
    val notUtf8: Boolean = false,
    val charset: java.nio.charset.Charset = Charsets.UTF_8,
    // Saved again with the byte order mark it was read with.
    val bom: Boolean = false,
)

sealed interface EditorSource {
    val key: Any
    val displayName: String
    val baseDir: String

    data class LocalFile(
        val path: String,
        val readOnly: Boolean = false,
        val titleOverride: String? = null,
        // How much is read for editing; more than this opens read-only.
        val maxBytes: Int = MAX_EDITOR_BYTES,
    ) : EditorSource {
        override val key: Any get() = "$path::$readOnly"
        override val displayName: String get() = titleOverride ?: File(path).name
        override val baseDir: String get() = File(path).parent ?: "/"
    }

    class Custom(
        override val key: Any,
        override val displayName: String,
        override val baseDir: String = "/",
        val load: suspend () -> EditorLoaded,
        val save: (suspend (String) -> Result<Unit>)? = null,
    ) : EditorSource
}

// A null charset means UTF-8, or what a byte order mark says.
private suspend fun loadLocalEditorFile(path: String, forceReadOnly: Boolean, notFound: String, cantRead: String, maxBytes: Int = MAX_EDITOR_BYTES, charset: java.nio.charset.Charset? = null): EditorLoaded {
    val file = File(path)
    val viaShizuku = RootAccess.reads(path) && !file.canRead()
    if (!viaShizuku && (!file.exists() || !file.isFile)) {
        return EditorLoaded("", 0, false, false, notFound)
    }
    return runCatching {
        val shizukuRead = if (viaShizuku) RootAccess.readStart(path, maxBytes).getOrThrow() else null
        val total = shizukuRead?.second ?: file.length()
        val truncated = total > maxBytes
        val toRead = total.coerceAtMost(maxBytes.toLong()).toInt()
        val bytes = shizukuRead?.first ?: ByteArray(toRead)
        var offset = shizukuRead?.first?.size ?: 0
        if (shizukuRead == null) {
            FileInputStream(file).use { input ->
                while (offset < toRead) {
                    val n = input.read(bytes, offset, toRead - offset)
                    if (n <= 0) break
                    offset += n
                }
            }
        }
        val mark = bomOf(bytes, offset)?.takeIf { charset == null || it.first == charset }
        val cs = charset ?: mark?.first ?: Charsets.UTF_8
        val skip = mark?.second ?: 0
        val text = String(bytes, skip, offset - skip, cs)
        val notUtf8 = !truncated && !isTextIn(cs, bytes, skip, offset - skip)
        EditorLoaded(
            content = text,
            totalBytes = total,
            truncated = truncated,
            writable = !forceReadOnly && !truncated && !notUtf8 && RootAccess.canSave(path),
            notUtf8 = notUtf8,
            charset = cs,
            bom = mark != null,
        )
    }.getOrElse { e ->
        EditorLoaded("", 0, false, false, e.message ?: cantRead)
    }
}

private suspend fun saveLocalEditorFile(path: String, content: String, charset: java.nio.charset.Charset = Charsets.UTF_8, bom: Boolean = false): Result<Unit> = runCatching {
    val target = File(path)
    val parent = target.parentFile
    val bytes = encodeText(content, charset, bom)
    if (parent == null) {
        target.writeBytes(bytes)
        return@runCatching
    }
    if (RootAccess.neededToSave(path)) {
        RootAccess.save(path, bytes).getOrThrow()
        return@runCatching
    }
    // A short unique name, so long names and two saves can't clash.
    val tmp = File(parent, ".${java.util.UUID.randomUUID()}.hatch-edit")
    try {
        // Synced before replacing, so a power cut can't empty the file.
        FileOutputStream(tmp).use { out ->
            out.write(bytes)
            out.fd.sync()
        }
        if (!tmp.renameTo(target)) throw java.io.IOException(Words.get(FilesR.string.files_save_failed_named, target.name))
    } finally {
        if (tmp.exists()) runCatching { tmp.delete() }
    }
}

@Composable
fun FileEditorDialog(
    source: EditorSource,
    initialHtmlPreview: Boolean,
    onOpenWith: (() -> Unit)? = null,
    onShare: (() -> Unit)? = null,
    // The file's location for Copy location; null if none.
    location: String? = null,
    // Line by line instead of one text field; null hides the switch.
    lineMode: Boolean = false,
    onLineModeChange: ((Boolean) -> Unit)? = null,
    onSaved: () -> Unit = {},
    onDismiss: () -> Unit,
) {
    // Recent files and Save as switch the editor to another file.
    var current by remember { mutableStateOf(source) }
    val switched = current !== source
    val name = current.displayName
    val supportsHtml = remember(name) { isHtmlFile(name) }
    val syntax = remember(name) { Syntax.forName(name) }
    val formats = rememberFormats()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val editorContext = LocalContext.current
    val editorResources = LocalResources.current

    var loaded by remember(current.key) { mutableStateOf<EditorLoaded?>(null) }
    var savedText by remember(current.key) { mutableStateOf("") }
    var value by remember(current.key) { mutableStateOf(TextFieldValue("")) }
    var htmlPreview by remember(current.key) { mutableStateOf(initialHtmlPreview && supportsHtml) }
    var wordWrap by remember { mutableStateOf(true) }
    var showFind by remember { mutableStateOf(false) }
    var findQuery by remember { mutableStateOf("") }
    var matchCase by remember { mutableStateOf(false) }
    var wholeWord by remember { mutableStateOf(false) }
    var useRegex by remember { mutableStateOf(false) }
    var showReplace by remember { mutableStateOf(false) }
    var replaceWith by remember { mutableStateOf("") }
    var matchIndex by remember(current.key) { mutableIntStateOf(0) }
    // Where to look for the next match after a replace.
    var resumeAt by remember(current.key) { mutableStateOf<Pair<Int, Int>?>(null) }
    var saving by remember(current.key) { mutableStateOf(false) }
    // Runs once unsaved changes are saved or dropped.
    var afterConfirm by remember { mutableStateOf<(() -> Unit)?>(null) }
    var overflowOpen by remember { mutableStateOf(false) }
    var pendingLineMode by remember { mutableStateOf<Boolean?>(null) }
    var highlight by remember { mutableStateOf(EditorRecents.highlight(editorContext)) }
    var showGoTo by remember { mutableStateOf(false) }
    var showSaveAs by remember { mutableStateOf(false) }
    var showInfo by remember { mutableStateOf(false) }
    var showRecents by remember { mutableStateOf(false) }
    var showEncoding by remember { mutableStateOf(false) }
    var showTextSize by remember { mutableStateOf(false) }
    var textSize by remember { mutableFloatStateOf(EditorRecents.textSize(editorContext)) }
    // The encoding to read the file in; null means UTF-8 or its byte order mark.
    var openAs by remember { mutableStateOf<java.nio.charset.Charset?>(null) }
    // Goes up to read the file again, even the same one in the same encoding.
    var reload by remember { mutableIntStateOf(0) }
    // The encoding the next save writes, which Convert can change.
    var encoding by remember(current.key) { mutableStateOf(Charsets.UTF_8) }
    var bom by remember(current.key) { mutableStateOf(false) }
    val vScroll = rememberScrollState()
    val hScroll = rememberScrollState()
    var layout by remember { mutableStateOf<androidx.compose.ui.text.TextLayoutResult?>(null) }
    var lines by remember(current.key) { mutableStateOf<LineEditorState?>(null) }
    // The line-mode version last saved; -1 when it never was.
    var linesSaved by remember(current.key) { mutableIntStateOf(0) }
    // The line to show once the text is laid out.
    var restoreLine by remember(current.key) { mutableIntStateOf(-1) }
    val textFocus = remember { FocusRequester() }
    var textRefocus by remember { mutableStateOf(false) }
    var textFocused by remember { mutableStateOf(false) }
    val textHistory = remember(current.key) { EditHistory<TextFieldValue>(weigh = { it.text.length + 16 }, budget = 16_000_000) }
    val listState = rememberLazyListState()

    val converted = loaded.let { it != null && (it.charset != encoding || it.bom != bom) }
    val dirty = loaded != null && loaded?.error == null && (converted ||
        lines.let { st -> if (st == null) value.text != savedText else st.version != linesSaved })
    val query = remember(findQuery, matchCase, wholeWord, useRegex) { FindQuery(findQuery, matchCase, wholeWord, useRegex) }
    val pattern = if (showFind && !htmlPreview) query.pattern else null
    var found by remember(current.key) { mutableStateOf(Found()) }
    LaunchedEffect(current.key, value.text, pattern, lines, lines?.edits) {
        val st = lines
        val text = if (st == null) value.text else null
        val edits = st?.edits ?: -1
        if (pattern == null) {
            found = Found()
            return@LaunchedEffect
        }
        // Half-typed patterns can be slow, so they wait for a pause in typing.
        if (query.regex) delay(150)
        val inLines = st?.doc?.lines?.toList()
        found = searchAside { stopped ->
            if (inLines != null) Found(pattern, null, edits, lines = findInLines(inLines, pattern, stopped = stopped))
            else Found(pattern, text, edits, ranges = findRanges(text.orEmpty(), pattern, stopped = stopped))
        } ?: Found(pattern, text, edits, failed = true)
    }
    val matches = found.ranges
    val lineMatches = found.lines
    fun foundIsCurrent(): Boolean = found.pattern === pattern &&
        lines.let { if (it != null) found.edits == it.edits else found.text == value.text }
    val matchCount = if (lines != null) lineMatches.size else matches.size
    val writable = loaded?.writable == true && !htmlPreview
    val savedLabel = stringResource(R.string.ui_editor_saved)
    val saveErrorLabel = stringResource(R.string.ui_editor_save_failed)
    val notFoundLabel = stringResource(R.string.ui_editor_not_found)
    val cantReadLabel = stringResource(R.string.ui_editor_cant_read)
    val readOnlyLabel = stringResource(R.string.ui_editor_read_only)
    val copiedLabel = stringResource(R.string.ui_editor_copied)

    fun saveError(e: Throwable, charset: java.nio.charset.Charset): String = when (e) {
        is java.nio.charset.CharacterCodingException -> editorResources.getString(R.string.ui_large_text_cant_encode, charset.displayName())
        else -> e.message ?: saveErrorLabel
    }
    // Shown in Document info and Copy location; app-private copies have none.
    val shownPath = when {
        switched -> (current as? EditorSource.LocalFile)?.path
        location != null -> location
        else -> (current as? EditorSource.LocalFile)?.takeIf { !it.readOnly }?.path
    }

    fun currentText(): String = lines?.doc?.text() ?: value.text

    // The first line on screen, kept for the next time the file opens.
    fun topLine(): Int {
        if (lines != null) return listState.firstVisibleItemIndex
        val shown = layout ?: return 0
        val at = shown.getOffsetForPosition(androidx.compose.ui.geometry.Offset(0f, vScroll.value.toFloat()))
        return lineOfOffset(value.text, at)
    }

    fun scrollTextTo(offset: Int) {
        val shown = layout ?: return
        val at = offset.coerceIn(0, shown.layoutInput.text.length)
        scope.launch { vScroll.animateScrollTo((shown.getLineTop(shown.getLineForOffset(at)) - 200f).toInt().coerceAtLeast(0)) }
        if (!wordWrap) scope.launch { hScroll.animateScrollTo((shown.getHorizontalPosition(at, true) - 100f).toInt().coerceAtLeast(0)) }
    }

    // The setting can arrive while the file loads.
    val lineModeNow by rememberUpdatedState(lineMode)
    LaunchedEffect(current.key, openAs, reload) {
        val src = current
        val charset = openAs
        val result = when (src) {
            is EditorSource.LocalFile -> withContext(Dispatchers.IO) { loadLocalEditorFile(src.path, src.readOnly, notFoundLabel, cantReadLabel, src.maxBytes, charset) }
            is EditorSource.Custom -> src.load()
        }
        loaded = result
        encoding = result.charset
        bom = result.bom
        textHistory.clear()
        savedText = result.content
        lines = if (lineModeNow) LineEditorState(result.content) else null
        value = TextFieldValue(if (lineModeNow) "" else result.content)
        linesSaved = 0
        listState.scrollToItem(0)
        vScroll.scrollTo(0)
        if (src is EditorSource.LocalFile && !src.readOnly && result.error == null) {
            restoreLine = EditorRecents.lineOf(editorContext, src.path)
            EditorRecents.put(editorContext, src.path, restoreLine)
        }
    }

    // Keeps the place in the file for the next time it opens.
    DisposableEffect(current.key) {
        val src = current
        onDispose {
            if (src is EditorSource.LocalFile && !src.readOnly && loaded?.error == null && loaded != null) {
                EditorRecents.put(editorContext, src.path, topLine())
            }
        }
    }

    // The switch waits for the menu to fade out, so the two never overlap.
    LaunchedEffect(pendingLineMode) {
        val on = pendingLineMode ?: return@LaunchedEffect
        delay(MENU_FADE_MS)
        onLineModeChange?.invoke(on)
        pendingLineMode = null
    }

    // Switching modes keeps unsaved changes and the place in the file.
    LaunchedEffect(lineMode) {
        if (loaded == null) return@LaunchedEffect
        val st = lines
        if (lineMode && st == null) {
            val top = topLine()
            textHistory.clear()
            linesSaved = if (value.text == savedText) 0 else -1
            lines = LineEditorState(value.text)
            value = TextFieldValue("")
            // Placed before the first frame, so the list never shows the top first.
            listState.requestScrollToItem(top.coerceAtLeast(0))
        } else if (!lineMode && st != null) {
            restoreLine = topLine()
            val text = st.doc.text()
            val at = st.cursor()?.let { (line, column) -> offsetOfLine(text, line) + column } ?: 0
            textRefocus = st.cursor() != null
            value = TextFieldValue(text, TextRange(at.coerceIn(0, text.length)))
            lines = null
        }
    }

    LaunchedEffect(lines, restoreLine) {
        val st = lines ?: return@LaunchedEffect
        if (restoreLine > 0) {
            listState.scrollToItem(restoreLine.coerceAtMost(st.doc.lines.lastIndex))
            restoreLine = -1
        }
    }

    LaunchedEffect(layout, restoreLine) {
        val shown = layout ?: return@LaunchedEffect
        if (lines != null || restoreLine <= 0) return@LaunchedEffect
        if (vScroll.maxValue > 0) {
            val at = offsetOfLine(value.text, restoreLine).coerceAtMost(shown.layoutInput.text.length)
            vScroll.scrollTo(shown.getLineTop(shown.getLineForOffset(at)).toInt())
        }
        restoreLine = -1
    }

    // Editing goes on in the normal view after leaving Line by line.
    LaunchedEffect(lines, textRefocus) {
        if (lines != null || !textRefocus) return@LaunchedEffect
        runCatching { textFocus.requestFocus() }
        textRefocus = false
    }

    fun requestClose() {
        if (dirty) afterConfirm = onDismiss else onDismiss()
    }

    fun saveNow(after: (() -> Unit)? = null) {
        if (saving || loaded?.writable != true) return
        saving = true
        val contentToWrite = currentText()
        val versionAtSave = lines?.version ?: 0
        val src = current
        val cs = encoding
        val withBom = bom
        scope.launch {
            val result = when (src) {
                is EditorSource.LocalFile -> withContext(Dispatchers.IO) { saveLocalEditorFile(src.path, contentToWrite, cs, withBom) }
                is EditorSource.Custom -> src.save?.invoke(contentToWrite)
                    ?: Result.failure(UnsupportedOperationException(readOnlyLabel))
            }
            saving = false
            result.fold(
                onSuccess = {
                    savedText = contentToWrite
                    linesSaved = versionAtSave
                    loaded = loaded?.copy(charset = cs, bom = withBom)
                    onSaved()
                    if (after != null) after() else snackbar.showFastSnackbar(savedLabel)
                },
                onFailure = { e -> snackbar.showFastSnackbar(saveError(e, cs)) },
            )
        }
    }

    // Writes the text to a new file and goes on editing that one.
    fun saveAs(path: String) {
        showSaveAs = false
        val text = currentText()
        val top = topLine()
        val cs = encoding
        val withBom = bom
        scope.launch {
            withContext(Dispatchers.IO) { saveLocalEditorFile(path, text, cs, withBom) }.fold(
                onSuccess = {
                    EditorRecents.put(editorContext, path, top)
                    openAs = cs
                    reload += 1
                    current = EditorSource.LocalFile(path)
                    onSaved()
                    snackbar.showFastSnackbar(editorResources.getString(R.string.ui_editor_saved_as, File(path).name))
                },
                onFailure = { e -> snackbar.showFastSnackbar(saveError(e, cs)) },
            )
        }
    }

    fun openRecent(entry: EditorRecents.Entry) {
        showRecents = false
        val go = {
            openAs = null
            reload += 1
            current = EditorSource.LocalFile(entry.path)
        }
        if (dirty) afterConfirm = go else go()
    }

    // Reads the file again in another encoding.
    fun reopenAs(charset: java.nio.charset.Charset) {
        showEncoding = false
        val go = {
            (current as? EditorSource.LocalFile)?.let { EditorRecents.put(editorContext, it.path, topLine()) }
            openAs = charset
            reload += 1
        }
        if (dirty) afterConfirm = go else go()
    }

    // Keeps the text; the next save writes it in this encoding.
    fun convertTo(charset: java.nio.charset.Charset) {
        showEncoding = false
        bom = charset == Charsets.UTF_16LE || charset == Charsets.UTF_16BE || (bom && charset == Charsets.UTF_8)
        encoding = charset
    }

    fun jumpToMatch(index: Int) {
        if (!foundIsCurrent()) return
        val st = lines
        if (st != null) {
            if (lineMatches.isEmpty()) return
            val safe = index.mod(lineMatches.size)
            matchIndex = safe
            val m = lineMatches[safe]
            st.mark = m
            st.spot = -1
            scope.launch { listState.scrollToItem((m.line - 3).coerceAtLeast(0)) }
            return
        }
        if (matches.isEmpty()) return
        val safe = index.mod(matches.size)
        matchIndex = safe
        val r = matches[safe]
        value = value.copy(selection = TextRange(r.first, r.last + 1))
        scrollTextTo(r.first)
    }

    // After a replace, the next match is the first one past it.
    LaunchedEffect(found) {
        val (line, column) = resumeAt ?: return@LaunchedEffect
        if (!foundIsCurrent()) return@LaunchedEffect
        resumeAt = null
        val next = if (lines != null) {
            lineMatches.indexOfFirst { it.line > line || (it.line == line && it.start >= column) }
        } else {
            matches.indexOfFirst { it.first >= column }
        }
        if (matchCount > 0) jumpToMatch(if (next < 0) 0 else next)
    }

    fun replaceCurrent() {
        val re = pattern ?: return
        if (!foundIsCurrent()) return
        val with = query.replacement(replaceWith)
        val st = lines
        if (st != null) {
            val m = st.mark
            if (m == null || m !in lineMatches) {
                jumpToMatch(matchIndex)
                return
            }
            val end = st.replaceOne(m, re, with) ?: return
            resumeAt = m.line to end
            return
        }
        val r = matches.getOrNull(matchIndex.coerceAtMost(matches.lastIndex.coerceAtLeast(0)))
        if (r == null || value.selection != TextRange(r.first, r.last + 1)) {
            jumpToMatch(matchIndex)
            return
        }
        val (text, end) = replaceAt(value.text, r.first, re, with) ?: return
        textHistory.before(null) { value }
        value = TextFieldValue(text, TextRange(end))
        resumeAt = 0 to end
    }

    fun replaceAll() {
        val re = pattern ?: return
        val with = query.replacement(replaceWith)
        val st = lines
        val before = value.text
        val version = st?.version
        val inLines = st?.doc?.lines?.toList()
        scope.launch {
            val done = searchAside { stopped ->
                if (inLines != null) replaceInLines(inLines, re, with, stopped) else replaceAllIn(before, re, with).let { (text, k) -> listOf(text) to k }
            }
            // Typing went on meanwhile, so the answer is for older text.
            if (lines !== st || st?.version != version || (st == null && value.text != before)) return@launch
            if (done == null) {
                snackbar.showFastSnackbar(editorResources.getString(R.string.ui_editor_bad_pattern))
                return@launch
            }
            val (out, n) = done
            if (n > 0 && st != null) st.setReplaced(out)
            if (n > 0 && st == null) {
                textHistory.before(null) { value }
                value = TextFieldValue(out[0], TextRange(value.selection.start.coerceAtMost(out[0].length)))
            }
            snackbar.showFastSnackbar(editorResources.getString(R.string.ui_editor_replaced, n))
        }
    }

    fun goToLine(n: Int) {
        showGoTo = false
        val st = lines
        if (st != null) {
            val line = n.coerceIn(0, st.doc.lines.lastIndex)
            st.spot = line
            scope.launch { listState.scrollToItem((line - 3).coerceAtLeast(0)) }
            return
        }
        val at = offsetOfLine(value.text, n)
        value = value.copy(selection = TextRange(at))
        scrollTextTo(at)
    }

    fun undo() {
        val st = lines
        if (st != null) st.undo() else textHistory.undo(value)?.let { value = it }
    }

    fun redo() {
        val st = lines
        if (st != null) st.redo() else textHistory.redo(value)?.let { value = it }
    }

    fun copyToClipboard(text: String) {
        editorContext.getSystemService(android.content.ClipboardManager::class.java)
            ?.setPrimaryClip(android.content.ClipData.newPlainText(name, text))
    }

    Dialog(
        onDismissRequest = ::requestClose,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
        ),
    ) {
        BackHandler { requestClose() }
        Scaffold(
            modifier = Modifier.fillMaxSize().imePadding(),
            snackbarHost = { SnackbarHost(snackbar) },
            topBar = {
                TopAppBar(
                    navigationIcon = {
                        IconButton(onClick = ::requestClose) {
                            Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.ui_editor_back))
                        }
                    },
                    title = {
                        Column {
                            Text(
                                text = if (dirty) "$name •" else name,
                                maxLines = 1,
                                overflow = TextOverflow.MiddleEllipsis,
                            )
                            val subtitle = when {
                                loaded == null -> stringResource(R.string.ui_editor_loading)
                                htmlPreview -> stringResource(R.string.ui_editor_html_preview)
                                loaded?.writable == false -> stringResource(R.string.ui_editor_read_only)
                                else -> stringResource(R.string.ui_editor_text_mode)
                            }
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    },
                    actions = {
                        if (supportsHtml) {
                            IconButton(onClick = { htmlPreview = !htmlPreview }) {
                                Icon(
                                    if (htmlPreview) Icons.Outlined.Code else Icons.Outlined.Preview,
                                    contentDescription = stringResource(
                                        if (htmlPreview) R.string.ui_editor_edit_source else R.string.ui_editor_view_html,
                                    ),
                                )
                            }
                        }
                        val usable = !htmlPreview && loaded != null && loaded?.error == null
                        if (usable) {
                            IconButton(onClick = {
                                showFind = !showFind
                                if (!showFind) lines?.mark = null
                            }) {
                                Icon(Icons.Outlined.Search, contentDescription = stringResource(R.string.ui_editor_find))
                            }
                        }
                        if (usable && writable) {
                            val canUndo = lines?.history?.canUndo ?: textHistory.canUndo
                            val canRedo = lines?.history?.canRedo ?: textHistory.canRedo
                            IconButton(onClick = ::undo, enabled = canUndo) {
                                Icon(Icons.AutoMirrored.Outlined.Undo, contentDescription = stringResource(R.string.ui_editor_undo))
                            }
                            IconButton(onClick = ::redo, enabled = canRedo) {
                                Icon(Icons.AutoMirrored.Outlined.Redo, contentDescription = stringResource(R.string.ui_editor_redo))
                            }
                            IconButton(onClick = { saveNow() }, enabled = dirty && !saving) {
                                Icon(Icons.Outlined.Save, contentDescription = stringResource(R.string.ui_editor_save))
                            }
                        }
                        Box {
                            IconButton(onClick = { overflowOpen = true }) {
                                Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.ui_editor_more))
                            }
                            DropdownMenu(expanded = overflowOpen, onDismissRequest = { overflowOpen = false }) {
                                @Composable
                                fun item(label: Int, icon: androidx.compose.ui.graphics.vector.ImageVector, checked: Boolean? = null, onClick: () -> Unit) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(label)) },
                                        leadingIcon = { Icon(icon, contentDescription = null) },
                                        trailingIcon = if (checked != null) {
                                            { Checkbox(checked = checked, onCheckedChange = null) }
                                        } else {
                                            null
                                        },
                                        onClick = {
                                            overflowOpen = false
                                            onClick()
                                        },
                                    )
                                }
                                val info = loaded
                                if (usable) {
                                    if (onLineModeChange != null) item(R.string.ui_editor_line_mode, Icons.Outlined.FormatListNumbered, lineMode) { pendingLineMode = !lineMode }
                                    item(R.string.ui_editor_word_wrap, Icons.AutoMirrored.Outlined.WrapText, wordWrap) { wordWrap = !wordWrap }
                                    val st = lines
                                    if (st != null && syntax != null) {
                                        item(R.string.ui_editor_highlight, Icons.Outlined.Highlight, highlight) {
                                            highlight = !highlight
                                            EditorRecents.setHighlight(editorContext, highlight)
                                        }
                                    }
                                    if (st != null && writable) {
                                        item(R.string.ui_editor_crlf, Icons.AutoMirrored.Outlined.KeyboardReturn, st.doc.ending == "\r\n") {
                                            st.setEnding(if (st.doc.ending == "\r\n") "\n" else "\r\n")
                                        }
                                    }
                                    item(R.string.ui_large_text_go_to_line, Icons.Outlined.Tag) { showGoTo = true }
                                }
                                item(R.string.ui_editor_recent, Icons.Outlined.History) { showRecents = true }
                                if (info != null && info.error == null && !info.truncated && !info.notUtf8) {
                                    item(R.string.ui_editor_save_as, Icons.Outlined.SaveAs) { showSaveAs = true }
                                }
                                if (usable) item(R.string.ui_editor_text_size, Icons.Outlined.FormatSize) { showTextSize = true }
                                if (current is EditorSource.LocalFile && info != null && info.error == null && !htmlPreview) {
                                    item(R.string.ui_editor_info_encoding, Icons.Outlined.Language) { showEncoding = true }
                                }
                                if (!switched && onOpenWith != null) item(R.string.ui_editor_open_with, Icons.AutoMirrored.Outlined.OpenInNew) { onOpenWith() }
                                if (!switched && onShare != null) item(R.string.ui_editor_share, Icons.Outlined.Share) { onShare() }
                                if (usable) item(R.string.ui_editor_doc_info, Icons.Outlined.Info) { showInfo = true }
                                val copyPath = if (switched) shownPath else location
                                if (copyPath != null) item(R.string.ui_copy_location, Icons.Outlined.ContentCopy) { copyToClipboard(copyPath) }
                            }
                        }
                    },
                )
            },
            bottomBar = {
                val info = loaded ?: return@Scaffold
                if (info.error != null) return@Scaffold
                Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
                    Column {
                        HorizontalDivider()
                        val editing = lines?.takeIf { it.active >= 0 && it.picked.isEmpty() && writable }
                        if (editing != null) {
                            SymbolBar(editing)
                            HorizontalDivider()
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val st = lines
                            val lineCount = if (st != null) st.doc.lines.size else remember(value.text) { if (value.text.isEmpty()) 0 else value.text.count { it == '\n' } + 1 }
                            val chars = if (st != null) remember(st, st.edits) { st.doc.length().coerceAtMost(Int.MAX_VALUE.toLong()).toInt() } else value.text.length
                            Text(
                                text = stringResource(R.string.ui_editor_stats, lineCount, chars, formats.shortSize(info.totalBytes)),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            val spot = if (st != null) st.cursor() else remember(value.text, value.selection.start) { cursorOf(value.text, value.selection.start) }
                            if (spot != null && !htmlPreview) {
                                Text(
                                    text = stringResource(R.string.ui_editor_position, spot.first + 1, spot.second + 1),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    modifier = Modifier.clickable { showGoTo = true },
                                )
                            }
                            val crlf = st?.doc?.ending == "\r\n"
                            Text(
                                text = when {
                                    info.truncated -> stringResource(R.string.ui_editor_truncated_badge)
                                    info.notUtf8 -> stringResource(R.string.ui_editor_read_only)
                                    dirty -> stringResource(R.string.ui_editor_modified)
                                    !info.writable -> stringResource(R.string.ui_editor_read_only)
                                    else -> encodingLabel(encoding, bom) + if (crlf) " · CR LF" else ""
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (dirty) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }
                }
            },
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                val info = loaded
                if (info == null) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                    return@Column
                }
                if (info.error != null) {
                    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                        Text(info.error, color = MaterialTheme.colorScheme.error)
                    }
                    return@Column
                }
                if (info.notUtf8) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 16.dp, end = 8.dp)) {
                            Text(
                                text = stringResource(R.string.ui_editor_not_utf8_banner, encodingLabel(info.charset, false)),
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f).padding(vertical = 8.dp),
                            )
                            if (current is EditorSource.LocalFile) {
                                TextButton(onClick = { showEncoding = true }) { Text(stringResource(R.string.ui_editor_choose_encoding)) }
                            }
                        }
                    }
                }
                if (info.truncated) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = stringResource(R.string.ui_editor_truncated_banner, formats.shortSize(info.totalBytes)),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                }
                if (showFind && !htmlPreview) {
                    FindBar(
                        query = findQuery,
                        onQuery = {
                            findQuery = it
                            matchIndex = 0
                            lines?.mark = null
                        },
                        position = if (matchCount == 0) "0" else "${matchIndex.coerceAtMost(matchCount - 1) + 1}/$matchCount",
                        invalid = query.invalid || found.failed,
                        matchCase = matchCase,
                        onMatchCase = { matchCase = it },
                        wholeWord = wholeWord,
                        onWholeWord = { wholeWord = it },
                        regex = useRegex,
                        onRegex = { useRegex = it },
                        canReplace = writable,
                        showReplace = showReplace && writable,
                        onShowReplace = { showReplace = it },
                        replaceWith = replaceWith,
                        onReplaceWith = { replaceWith = it },
                        onPrevious = { jumpToMatch(matchIndex - 1) },
                        onNext = { jumpToMatch(matchIndex + 1) },
                        hasMatches = matchCount > 0,
                        onReplace = ::replaceCurrent,
                        onReplaceAll = ::replaceAll,
                        onClose = {
                            showFind = false
                            lines?.mark = null
                        },
                    )
                    HorizontalDivider()
                }
                if (htmlPreview) {
                    HtmlViewerPane(
                        html = currentText(),
                        baseDir = current.baseDir,
                        isSvg = extensionOf(name) == "svg",
                        modifier = Modifier.fillMaxSize(),
                    )
                } else if (lines != null) {
                    val st = lines ?: return@Column
                    if (st.picked.isNotEmpty()) {
                        PickedLinesBar(
                            count = st.picked.size,
                            editable = info.writable,
                            onCopy = {
                                copyToClipboard(st.doc.copy(st.picked))
                                st.picked = emptySet()
                                scope.launch { snackbar.showFastSnackbar(copiedLabel) }
                            },
                            onCut = {
                                copyToClipboard(st.doc.copy(st.picked))
                                st.deletePicked()
                            },
                            onDelete = { st.deletePicked() },
                            onPickAll = { st.pickAll() },
                            onDuplicate = { st.duplicatePicked() },
                            onMove = { st.movePicked(it) },
                            onSort = { st.sortPicked() },
                            onClose = { st.picked = emptySet() },
                        )
                        HorizontalDivider()
                    }
                    LineEditorPane(
                        state = st,
                        editable = info.writable,
                        wrap = wordWrap,
                        textStyle = editorTextStyle(textSize),
                        listState = listState,
                        hScroll = hScroll,
                        syntax = if (highlight) syntax else null,
                        found = found.byLine,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    val editorModifier = if (wordWrap) {
                        Modifier.fillMaxSize().verticalScroll(vScroll).padding(16.dp)
                    } else {
                        Modifier.fillMaxSize().verticalScroll(vScroll).horizontalScroll(hScroll).padding(16.dp)
                    }
                    // Gaining focus scrolls to the cursor, so it moves to the touch first.
                    val placeCursor = Modifier.pointerInput(current.key) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            val shown = layout
                            if (!textFocused && shown != null && shown.layoutInput.text.text == value.text) {
                                value = value.copy(selection = TextRange(shown.getOffsetForPosition(down.position)))
                            }
                        }
                    }
                    Box(Modifier.fillMaxSize()) {
                        BasicTextField(
                            value = value,
                            onValueChange = { v ->
                                if (info.writable) {
                                    if (v.text != value.text) {
                                        val step = v.text.length - value.text.length
                                        textHistory.before(if (step == 1 || step == -1) "typing" else null) { value }
                                    }
                                    value = v
                                }
                            },
                            readOnly = !info.writable,
                            textStyle = editorTextStyle(textSize),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            onTextLayout = { layout = it },
                            // Hidden until it has scrolled back to the place, so the top never flashes.
                            modifier = editorModifier.then(placeCursor).onFocusChanged { textFocused = it.isFocused }.focusRequester(textFocus).graphicsLayer { alpha = if (restoreLine > 0) 0f else 1f },
                        )
                        ScrollStateFastScrollbar(vScroll, Modifier.align(Alignment.TopEnd))
                    }
                }
            }
        }
    }

    afterConfirm?.let { then ->
        AlertDialog(
            onDismissRequest = { afterConfirm = null },
            title = { Text(stringResource(R.string.ui_editor_unsaved_title)) },
            text = { Text(stringResource(R.string.ui_editor_unsaved_body, name)) },
            confirmButton = {
                TextButton(onClick = {
                    afterConfirm = null
                    saveNow(after = then)
                }) { Text(stringResource(R.string.ui_editor_save)) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { afterConfirm = null }) { Text(stringResource(R.string.ui_cancel)) }
                    TextButton(onClick = {
                        afterConfirm = null
                        then()
                    }) { Text(stringResource(R.string.ui_editor_discard)) }
                }
            },
        )
    }
    if (showGoTo) {
        val count = lines?.doc?.lines?.size ?: remember(value.text) { value.text.count { it == '\n' } + 1 }
        GoToLineDialog(count = count, onGo = ::goToLine, onDismiss = { showGoTo = false })
    }
    if (showSaveAs) {
        @Suppress("DEPRECATION")
        val downloads = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS).path
        val folder = shownPath?.let { File(it).parent } ?: downloads
        SaveAsDialog(folder = folder, name = name, onSave = ::saveAs, onDismiss = { showSaveAs = false })
    }
    if (showInfo) {
        val facts = remember {
            val st = lines
            if (st != null) docFacts(st.doc.lines, st.doc.ending) else LineText.of(value.text).let { docFacts(it.lines, it.ending) }
        }
        val bytes = remember {
            if (encoding == Charsets.UTF_8) facts.bytes + if (bom) 3 else 0 else runCatching { encodeText(currentText(), encoding, bom).size.toLong() }.getOrDefault(facts.bytes)
        }
        DocInfoDialog(name = name, path = shownPath, facts = facts.copy(bytes = bytes), encoding = encodingLabel(encoding, bom), onDismiss = { showInfo = false })
    }
    if (showEncoding) {
        EncodingDialog(
            current = encoding,
            canConvert = loaded?.writable == true,
            onReopen = ::reopenAs,
            onConvert = ::convertTo,
            onDismiss = { showEncoding = false },
        )
    }
    if (showTextSize) {
        TextSizeDialog(
            size = textSize,
            onSize = { textSize = it },
            onDismiss = {
                showTextSize = false
                EditorRecents.setTextSize(editorContext, textSize)
            },
        )
    }
    if (showRecents) {
        RecentFilesDialog(current = (current as? EditorSource.LocalFile)?.path, onOpen = ::openRecent, onDismiss = { showRecents = false })
    }
}

// The line an offset is on, counting from 0.
fun lineOfOffset(text: String, offset: Int): Int {
    var n = 0
    for (i in 0 until offset.coerceIn(0, text.length)) if (text[i] == '\n') n++
    return n
}

// Where line n starts; the end of the text if it has fewer lines.
fun offsetOfLine(text: String, line: Int): Int {
    var at = 0
    repeat(line) {
        val next = text.indexOf('\n', at)
        if (next < 0) return text.length
        at = next + 1
    }
    return at
}

fun cursorOf(text: String, offset: Int): Pair<Int, Int> {
    val at = offset.coerceIn(0, text.length)
    val start = text.lastIndexOf('\n', at - 1) + 1
    return lineOfOffset(text, at) to at - start
}

@Composable
private fun editorTextStyle(size: Float): TextStyle = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontSize = size.sp,
    lineHeight = (size * 20f / 13f).sp,
    color = MaterialTheme.colorScheme.onSurface,
    // Every line exactly as tall, whatever font a character falls back to.
    platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false),
    lineHeightStyle = androidx.compose.ui.text.style.LineHeightStyle(
        alignment = androidx.compose.ui.text.style.LineHeightStyle.Alignment.Center,
        trim = androidx.compose.ui.text.style.LineHeightStyle.Trim.None,
    ),
)

fun encodingLabel(charset: java.nio.charset.Charset, bom: Boolean): String = charset.name() + if (bom) " BOM" else ""

@Composable
private fun FindBar(
    query: String,
    onQuery: (String) -> Unit,
    position: String,
    invalid: Boolean,
    matchCase: Boolean,
    onMatchCase: (Boolean) -> Unit,
    wholeWord: Boolean,
    onWholeWord: (Boolean) -> Unit,
    regex: Boolean,
    onRegex: (Boolean) -> Unit,
    canReplace: Boolean,
    showReplace: Boolean,
    onShowReplace: (Boolean) -> Unit,
    replaceWith: String,
    onReplaceWith: (String) -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    hasMatches: Boolean,
    onReplace: () -> Unit,
    onReplaceAll: () -> Unit,
    onClose: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = query,
                onValueChange = onQuery,
                singleLine = true,
                isError = invalid,
                placeholder = { Text(stringResource(R.string.ui_editor_find_hint)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false, imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onNext() }),
                modifier = Modifier.weight(1f),
            )
            if (query.isNotEmpty()) {
                Text(
                    text = position,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
            IconButton(onClick = onPrevious, enabled = hasMatches) {
                Icon(Icons.Outlined.KeyboardArrowUp, contentDescription = stringResource(R.string.ui_editor_previous_match))
            }
            IconButton(onClick = onNext, enabled = hasMatches) {
                Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = stringResource(R.string.ui_large_text_next))
            }
            if (canReplace) {
                IconButton(onClick = { onShowReplace(!showReplace) }) {
                    Icon(
                        Icons.Outlined.FindReplace,
                        contentDescription = stringResource(R.string.ui_editor_replace),
                        tint = if (showReplace) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            IconButton(onClick = onClose) {
                Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.ui_close))
            }
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.horizontalScroll(rememberScrollState()),
        ) {
            FilterChip(selected = matchCase, onClick = { onMatchCase(!matchCase) }, label = { Text(stringResource(R.string.ui_editor_match_case)) })
            FilterChip(selected = wholeWord, onClick = { onWholeWord(!wholeWord) }, label = { Text(stringResource(R.string.ui_editor_whole_word)) })
            FilterChip(selected = regex, onClick = { onRegex(!regex) }, label = { Text(stringResource(R.string.ui_editor_regex)) })
            if (invalid) {
                Text(stringResource(R.string.ui_editor_bad_pattern), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
            }
        }
        if (showReplace) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = replaceWith,
                    onValueChange = onReplaceWith,
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.ui_editor_replace_hint)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onReplace, enabled = hasMatches) { Text(stringResource(R.string.ui_editor_replace)) }
                TextButton(onClick = onReplaceAll, enabled = hasMatches) { Text(stringResource(R.string.ui_editor_replace_all)) }
            }
        }
    }
}

// Shown while lines are picked in line mode.
@Composable
private fun PickedLinesBar(
    count: Int,
    editable: Boolean,
    onCopy: () -> Unit,
    onCut: () -> Unit,
    onDelete: () -> Unit,
    onPickAll: () -> Unit,
    onDuplicate: () -> Unit,
    onMove: (Boolean) -> Unit,
    onSort: () -> Unit,
    onClose: () -> Unit,
) {
    var more by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onClose) {
            Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.ui_close))
        }
        Text(
            text = stringResource(R.string.ui_editor_picked, count),
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            modifier = Modifier.weight(1f),
        )
        if (editable) {
            IconButton(onClick = { onMove(true) }) {
                Icon(Icons.Outlined.ArrowUpward, contentDescription = stringResource(R.string.ui_editor_move_up))
            }
            IconButton(onClick = { onMove(false) }) {
                Icon(Icons.Outlined.ArrowDownward, contentDescription = stringResource(R.string.ui_editor_move_down))
            }
        }
        IconButton(onClick = onCopy) {
            Icon(Icons.Outlined.ContentCopy, contentDescription = stringResource(R.string.ui_editor_copy))
        }
        if (editable) {
            IconButton(onClick = onDelete) {
                Icon(Icons.Outlined.Delete, contentDescription = stringResource(R.string.ui_editor_delete_lines))
            }
        }
        Box {
            IconButton(onClick = { more = true }) {
                Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.ui_editor_more))
            }
            DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                @Composable
                fun item(label: Int, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
                    DropdownMenuItem(
                        text = { Text(stringResource(label)) },
                        leadingIcon = { Icon(icon, contentDescription = null) },
                        onClick = {
                            more = false
                            onClick()
                        },
                    )
                }
                item(R.string.ui_editor_select_all, Icons.Outlined.SelectAll, onPickAll)
                if (editable) {
                    item(R.string.ui_editor_cut, Icons.Outlined.ContentCut, onCut)
                    item(R.string.ui_editor_duplicate, Icons.Outlined.ControlPointDuplicate, onDuplicate)
                    item(R.string.ui_editor_sort, Icons.Outlined.SortByAlpha, onSort)
                }
            }
        }
    }
}

// Offline sandboxed WebView, torn down cleanly to avoid leaks.
@Composable
private fun HtmlViewerPane(
    html: String,
    baseDir: String,
    isSvg: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val webViewRef = remember { mutableStateOf<WebView?>(null) }
    val baseUrl = remember(baseDir) { "file://${baseDir.trimEnd('/')}/" }
    val mime = if (isSvg) "image/svg+xml" else "text/html"

    DisposableEffect(Unit) {
        onDispose {
            webViewRef.value?.let { wv ->
                wv.stopLoading()
                wv.loadUrl("about:blank")
                wv.clearHistory()
                wv.removeAllViews()
                wv.destroy()
            }
            webViewRef.value = null
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            WebView(ctx).apply {
                settings.javaScriptEnabled = false
                // Offline for real: a page can't fetch anything from the internet.
                settings.blockNetworkLoads = true
                // Pictures beside the page load; a page shown from "/" gets none.
                settings.allowFileAccess = baseDir.trimEnd('/').isNotEmpty()
                settings.allowContentAccess = false
                @Suppress("DEPRECATION")
                settings.allowFileAccessFromFileURLs = false
                @Suppress("DEPRECATION")
                settings.allowUniversalAccessFromFileURLs = false
                settings.builtInZoomControls = true
                settings.displayZoomControls = false
                settings.loadWithOverviewMode = true
                settings.useWideViewPort = true
                val root = runCatching { java.io.File(baseDir).canonicalPath }.getOrDefault("/").trimEnd('/') + "/"
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                        val url = request?.url ?: return true
                        // Only a tap opens a link; a page can't redirect on its own.
                        if (request?.hasGesture() == true && (url.scheme == "http" || url.scheme == "https" || url.scheme == "mailto")) {
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            }
                        }
                        return true
                    }

                    override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): android.webkit.WebResourceResponse? {
                        val url = request?.url ?: return null
                        if (url.scheme != "file") return null
                        // Files only from the page's own folder, never elsewhere.
                        val real = runCatching { java.io.File(url.path.orEmpty()).canonicalPath }.getOrNull()
                        if (real != null && root != "/" && real.startsWith(root)) return null
                        return android.webkit.WebResourceResponse("text/plain", "UTF-8", java.io.ByteArrayInputStream(ByteArray(0)))
                    }
                }
                webViewRef.value = this
            }
        },
        update = { wv ->
            val renderKey = Triple(baseUrl, html, mime)
            if (wv.tag != renderKey) {
                wv.tag = renderKey
                wv.loadDataWithBaseURL(baseUrl, html, mime, "UTF-8", null)
            }
        },
    )
}

// Material menus fade out in 75 ms.
private const val MENU_FADE_MS = 100L
