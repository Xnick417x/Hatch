package io.github.xnick417x.hatch.ui.components

import android.content.Intent
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.WrapText
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Preview
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.xnick417x.hatch.files.extensionOf
import io.github.xnick417x.hatch.ui.R
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Locale
import kotlinx.coroutines.Dispatchers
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
    // Not UTF-8: read-only, since saving would mangle characters.
    val notUtf8: Boolean = false,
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

private fun loadLocalEditorFile(path: String, forceReadOnly: Boolean, notFound: String, cantRead: String, maxBytes: Int = MAX_EDITOR_BYTES): EditorLoaded {
    val file = File(path)
    if (!file.exists() || !file.isFile) {
        return EditorLoaded("", 0, false, false, notFound)
    }
    return runCatching {
        val total = file.length()
        val truncated = total > maxBytes
        val toRead = total.coerceAtMost(maxBytes.toLong()).toInt()
        val bytes = ByteArray(toRead)
        var offset = 0
        FileInputStream(file).use { input ->
            while (offset < toRead) {
                val n = input.read(bytes, offset, toRead - offset)
                if (n <= 0) break
                offset += n
            }
        }
        val text = String(bytes, 0, offset, Charsets.UTF_8)
        val notUtf8 = !truncated && !isStrictUtf8(bytes, offset)
        EditorLoaded(
            content = text,
            totalBytes = total,
            truncated = truncated,
            writable = !forceReadOnly && file.canWrite() && !truncated && !notUtf8,
            notUtf8 = notUtf8,
        )
    }.getOrElse { e ->
        EditorLoaded("", 0, false, false, e.message ?: cantRead)
    }
}

private fun isStrictUtf8(bytes: ByteArray, length: Int): Boolean = runCatching {
    Charsets.UTF_8.newDecoder()
        .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
        .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
        .decode(java.nio.ByteBuffer.wrap(bytes, 0, length))
}.isSuccess

private fun saveLocalEditorFile(path: String, content: String): Result<Unit> = runCatching {
    val target = File(path)
    val parent = target.parentFile
    val bytes = content.toByteArray(Charsets.UTF_8)
    if (parent == null) {
        target.writeBytes(bytes)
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
        if (!tmp.renameTo(target)) throw java.io.IOException("Could not save ${target.name}.")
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
    onSaved: () -> Unit = {},
    onDismiss: () -> Unit,
) {
    val name = source.displayName
    val supportsHtml = remember(name) { isHtmlFile(name) }
    val formats = rememberFormats()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    var loaded by remember(source.key) { mutableStateOf<EditorLoaded?>(null) }
    var savedText by remember(source.key) { mutableStateOf("") }
    var value by remember(source.key) { mutableStateOf(TextFieldValue("")) }
    var htmlPreview by remember(source.key) { mutableStateOf(initialHtmlPreview && supportsHtml) }
    var wordWrap by remember(source.key) { mutableStateOf(true) }
    var showFind by remember(source.key) { mutableStateOf(false) }
    var findQuery by remember(source.key) { mutableStateOf("") }
    var matchIndex by remember(source.key) { mutableIntStateOf(0) }
    var saving by remember(source.key) { mutableStateOf(false) }
    var confirmDiscard by remember(source.key) { mutableStateOf(false) }
    var overflowOpen by remember(source.key) { mutableStateOf(false) }
    val vScroll = rememberScrollState()
    val hScroll = rememberScrollState()
    var layout by remember { mutableStateOf<androidx.compose.ui.text.TextLayoutResult?>(null) }

    val dirty = loaded != null && loaded?.error == null && value.text != savedText
    val matches = remember(value.text, findQuery, showFind) {
        if (showFind && findQuery.isNotEmpty()) findMatches(value.text, findQuery) else emptyList()
    }
    val savedLabel = stringResource(R.string.ui_editor_saved)
    val saveErrorLabel = stringResource(R.string.ui_editor_save_failed)
    val notFoundLabel = stringResource(R.string.ui_editor_not_found)
    val cantReadLabel = stringResource(R.string.ui_editor_cant_read)
    val readOnlyLabel = stringResource(R.string.ui_editor_read_only)

    LaunchedEffect(source.key) {
        val result = when (source) {
            is EditorSource.LocalFile -> withContext(Dispatchers.IO) { loadLocalEditorFile(source.path, source.readOnly, notFoundLabel, cantReadLabel, source.maxBytes) }
            is EditorSource.Custom -> source.load()
        }
        loaded = result
        savedText = result.content
        value = TextFieldValue(result.content)
    }

    fun requestClose() {
        if (dirty) confirmDiscard = true else onDismiss()
    }

    fun saveNow(closeAfter: Boolean = false) {
        if (saving || loaded?.writable != true) return
        saving = true
        val contentToWrite = value.text
        scope.launch {
            val result = when (source) {
                is EditorSource.LocalFile -> withContext(Dispatchers.IO) { saveLocalEditorFile(source.path, contentToWrite) }
                is EditorSource.Custom -> source.save?.invoke(contentToWrite)
                    ?: Result.failure(UnsupportedOperationException(readOnlyLabel))
            }
            saving = false
            result.fold(
                onSuccess = {
                    savedText = contentToWrite
                    onSaved()
                    if (closeAfter) {
                        onDismiss()
                    } else {
                        snackbar.showFastSnackbar(savedLabel)
                    }
                },
                onFailure = { e ->
                    snackbar.showFastSnackbar(e.message ?: saveErrorLabel)
                },
            )
        }
    }

    fun jumpToMatch(index: Int) {
        if (matches.isEmpty()) return
        val safe = ((index % matches.size) + matches.size) % matches.size
        matchIndex = safe
        val pos = matches[safe]
        value = value.copy(selection = TextRange(pos, (pos + findQuery.length).coerceAtMost(value.text.length)))
        // The editor isn't focused while Find is, so it is scrolled to the match here.
        val shown = layout ?: return
        val at = pos.coerceAtMost(shown.layoutInput.text.length)
        scope.launch { vScroll.animateScrollTo((shown.getLineTop(shown.getLineForOffset(at)) - 200f).toInt().coerceAtLeast(0)) }
        if (!wordWrap) scope.launch { hScroll.animateScrollTo((shown.getHorizontalPosition(at, true) - 100f).toInt().coerceAtLeast(0)) }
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
                        if (!htmlPreview && loaded?.error == null) {
                            IconButton(onClick = {
                                showFind = !showFind
                                if (!showFind) findQuery = ""
                            }) {
                                Icon(Icons.Outlined.Search, contentDescription = stringResource(R.string.ui_editor_find))
                            }
                            IconButton(onClick = { wordWrap = !wordWrap }) {
                                Icon(Icons.AutoMirrored.Outlined.WrapText, contentDescription = stringResource(R.string.ui_editor_wrap))
                            }
                            if (loaded?.writable == true) {
                                IconButton(onClick = { saveNow() }, enabled = dirty && !saving) {
                                    Icon(Icons.Outlined.Save, contentDescription = stringResource(R.string.ui_editor_save))
                                }
                            }
                        }
                        if (onOpenWith != null || onShare != null || location != null) {
                            Box {
                                IconButton(onClick = { overflowOpen = true }) {
                                    Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.ui_editor_more))
                                }
                                DropdownMenu(expanded = overflowOpen, onDismissRequest = { overflowOpen = false }) {
                                    if (onOpenWith != null) {
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.ui_editor_open_with)) },
                                            leadingIcon = { Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null) },
                                            onClick = {
                                                overflowOpen = false
                                                onOpenWith()
                                            },
                                        )
                                    }
                                    if (onShare != null) {
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.ui_editor_share)) },
                                            leadingIcon = { Icon(Icons.Outlined.Share, contentDescription = null) },
                                            onClick = {
                                                overflowOpen = false
                                                onShare()
                                            },
                                        )
                                    }
                                    if (location != null) {
                                        val editorContext = LocalContext.current
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.ui_copy_location)) },
                                            leadingIcon = { Icon(Icons.Outlined.ContentCopy, contentDescription = null) },
                                            onClick = {
                                                overflowOpen = false
                                                editorContext.getSystemService(android.content.ClipboardManager::class.java)
                                                    ?.setPrimaryClip(android.content.ClipData.newPlainText(name, location))
                                            },
                                        )
                                    }
                                }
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
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val lines = remember(value.text) { if (value.text.isEmpty()) 0 else value.text.count { it == '\n' } + 1 }
                            Text(
                                text = stringResource(R.string.ui_editor_stats, lines, value.text.length, formats.shortSize(info.totalBytes)),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = when {
                                    info.truncated -> stringResource(R.string.ui_editor_truncated_badge)
                                    info.notUtf8 -> stringResource(R.string.ui_editor_read_only)
                                    dirty -> stringResource(R.string.ui_editor_modified)
                                    !info.writable -> stringResource(R.string.ui_editor_read_only)
                                    else -> "UTF-8"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (dirty) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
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
                        Text(
                            text = stringResource(R.string.ui_editor_not_utf8_banner),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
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
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        OutlinedTextField(
                            value = findQuery,
                            onValueChange = {
                                findQuery = it
                                matchIndex = 0
                            },
                            singleLine = true,
                            placeholder = { Text(stringResource(R.string.ui_editor_find_hint)) },
                            modifier = Modifier.weight(1f),
                        )
                        if (findQuery.isNotEmpty()) {
                            Text(
                                text = if (matches.isEmpty()) "0" else "${(matchIndex % matches.size) + 1}/${matches.size}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 4.dp),
                            )
                            IconButton(onClick = { jumpToMatch(matchIndex - 1) }, enabled = matches.isNotEmpty()) {
                                Icon(Icons.Outlined.KeyboardArrowUp, contentDescription = null)
                            }
                            IconButton(onClick = { jumpToMatch(matchIndex + 1) }, enabled = matches.isNotEmpty()) {
                                Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = null)
                            }
                        }
                        IconButton(onClick = {
                            showFind = false
                            findQuery = ""
                        }) {
                            Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.ui_close))
                        }
                    }
                    HorizontalDivider()
                }
                if (htmlPreview) {
                    HtmlViewerPane(
                        html = value.text,
                        baseDir = source.baseDir,
                        isSvg = extensionOf(name) == "svg",
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    val editorModifier = if (wordWrap) {
                        Modifier.fillMaxSize().verticalScroll(vScroll).padding(16.dp)
                    } else {
                        Modifier.fillMaxSize().verticalScroll(vScroll).horizontalScroll(hScroll).padding(16.dp)
                    }
                    Box(Modifier.fillMaxSize()) {
                        BasicTextField(
                            value = value,
                            onValueChange = { if (info.writable) value = it },
                            readOnly = !info.writable,
                            textStyle = TextStyle(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 13.sp,
                                lineHeight = 20.sp,
                                color = MaterialTheme.colorScheme.onSurface,
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            onTextLayout = { layout = it },
                            modifier = editorModifier,
                        )
                        ScrollStateFastScrollbar(vScroll, Modifier.align(Alignment.TopEnd))
                    }
                }
            }
        }
    }

    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text(stringResource(R.string.ui_editor_unsaved_title)) },
            text = { Text(stringResource(R.string.ui_editor_unsaved_body, name)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDiscard = false
                    saveNow(closeAfter = true)
                }) { Text(stringResource(R.string.ui_editor_save)) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { confirmDiscard = false }) { Text(stringResource(R.string.ui_cancel)) }
                    TextButton(onClick = {
                        confirmDiscard = false
                        onDismiss()
                    }) { Text(stringResource(R.string.ui_editor_discard)) }
                }
            },
        )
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
