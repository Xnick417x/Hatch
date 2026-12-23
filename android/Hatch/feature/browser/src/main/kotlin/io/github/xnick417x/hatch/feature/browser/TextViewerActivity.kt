package io.github.xnick417x.hatch.feature.browser

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import io.github.xnick417x.hatch.data.DataGraph
import io.github.xnick417x.hatch.data.ThemeMode
import io.github.xnick417x.hatch.files.FilesGraph
import io.github.xnick417x.hatch.ui.components.EditorLoaded
import io.github.xnick417x.hatch.ui.components.EditorSource
import io.github.xnick417x.hatch.ui.components.FileEditorDialog as SharedFileEditorDialog
import io.github.xnick417x.hatch.ui.components.LargeTextViewer
import io.github.xnick417x.hatch.ui.components.MAX_EDITOR_BYTES
import io.github.xnick417x.hatch.ui.components.isLargeTextFile
import io.github.xnick417x.hatch.ui.theme.HatchZipTheme
import io.github.xnick417x.hatch.ui.theme.LocalResolvedTheme
import io.github.xnick417x.hatch.ui.theme.ThemeChoice
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// The text editor and viewer as its own screen.
object TextViewerLauncher {
    // Paths wait here under a token; other apps give links.
    private val pending = java.util.concurrent.ConcurrentHashMap<String, String>()

    internal fun open(context: Context, path: String, htmlPreview: Boolean) {
        val token = java.util.UUID.randomUUID().toString()
        pending[token] = path
        val intent = Intent(context, TextViewerActivity::class.java)
            .putExtra(EXTRA_TOKEN, token)
            .putExtra(EXTRA_HTML, htmlPreview)
        if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    internal fun take(token: String?): String? = token?.let { pending.remove(it) }

    internal const val EXTRA_TOKEN = "io.github.xnick417x.hatch.text.TOKEN"
    internal const val EXTRA_HTML = "io.github.xnick417x.hatch.text.HTML"
}

// Hatch Text Viewer: editor, or large-file viewer over 2 MB.
class TextViewerActivity : ComponentActivity() {
    // A big shared file is copied, since the viewer reads in pieces.
    private var tempCopy: File? = null

    // The phone file shown, saved for a recreated screen.
    private var shownPath: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Kept across a recreation, since the token is used up the first time.
        val localPath = savedInstanceState?.getString(STATE_PATH)
            ?: TextViewerLauncher.take(intent?.getStringExtra(TextViewerLauncher.EXTRA_TOKEN))
            ?: intent?.data?.takeIf { it.scheme == "file" }?.path?.takeIf(::isSharedStoragePath)
        val link = intent?.data?.takeIf { it.scheme == "content" }
        shownPath = localPath
        if (localPath == null && link == null) {
            finish()
            return
        }
        val html = intent?.getBooleanExtra(TextViewerLauncher.EXTRA_HTML, false) == true
        val settings = DataGraph.get(this).settings.settings
        setContent {
            val s by settings.collectAsState(initial = null)
            val choice = s?.let { current ->
                ThemeChoice(
                    dark = when (current.themeMode) {
                        ThemeMode.SYSTEM -> null
                        ThemeMode.LIGHT -> false
                        ThemeMode.DARK -> true
                    },
                    dynamicColor = current.dynamicColor,
                    hatchZipYellow = current.hatchZipYellow,
                    pureBlack = current.pureBlack,
                    highContrast = if (current.highContrast) true else null,
                )
            } ?: ThemeChoice()
            HatchZipTheme(choice) {
                val dark = LocalResolvedTheme.current.dark
                DisposableEffect(dark) {
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT) { dark },
                        navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT) { dark },
                    )
                    onDispose {}
                }
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
                    if (localPath != null) {
                        LocalText(localPath, html)
                    } else if (link != null) {
                        var canWrite by remember(link) { mutableStateOf<Boolean?>(null) }
                        LaunchedEffect(link) { canWrite = withContext(Dispatchers.IO) { canWriteTo(link) } }
                        canWrite?.let { LinkedText(link, html, it) }
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        shownPath?.let { outState.putString(STATE_PATH, it) }
    }

    override fun onDestroy() {
        tempCopy?.parentFile?.deleteRecursively()
        super.onDestroy()
    }

    @androidx.compose.runtime.Composable
    private fun LocalText(path: String, html: Boolean) {
        // Checked off main: sizes can be slow right after an update.
        val large by androidx.compose.runtime.produceState<Boolean?>(null, path) {
            value = withContext(Dispatchers.IO) { !html && isLargeTextFile(path) }
        }
        if (large == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return
        }
        val reachable = remember(path) { File(path).canRead() }
        if (large == true) {
            LargeTextViewer(path, editable = true) { finish() }
        } else {
            SharedFileEditorDialog(
                source = EditorSource.LocalFile(path = path, readOnly = false),
                initialHtmlPreview = html,
                // Other apps can't reach a file only Shizuku can read.
                onOpenWith = if (reachable) ({ FilesGraph.get(this).opener.openWith(path) }) else null,
                onShare = if (reachable) ({ FilesGraph.get(this).opener.share(listOf(path)) }) else null,
                location = path,
                lineMode = lineEditorOn(),
                onLineModeChange = ::setLineEditor,
                onDismiss = { finish() },
            )
        }
    }

    // A shared file, saved back only if that app allows writing.
    @androidx.compose.runtime.Composable
    private fun LinkedText(uri: Uri, html: Boolean, canWrite: Boolean) {
        var info by remember(uri) { mutableStateOf<Pair<String, Long>?>(null) }
        var largeCopy by remember(uri) { mutableStateOf<String?>(null) }
        LaunchedEffect(uri) {
            info = withContext(Dispatchers.IO) { nameAndSize(uri) }
        }
        val known = info
        if (known == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return
        }
        val (name, size) = known
        if (!html && size > MAX_EDITOR_BYTES) {
            LaunchedEffect(uri) {
                largeCopy = withContext(Dispatchers.IO) {
                    runCatching {
                        // Own folder per copy and a safe name, so it can't escape.
                        val out = File(File(cacheDir, "text_viewer/${java.util.UUID.randomUUID()}").apply { mkdirs() }, safeFileName(name, "text.txt"))
                        contentResolver.openInputStream(uri)?.use { input -> out.outputStream().use { input.copyTo(it) } }
                        tempCopy = out
                        out.path
                    }.getOrNull()
                }
            }
            val copy = largeCopy
            if (copy == null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            } else {
                LargeTextViewer(copy) { finish() }
            }
            return
        }
        val source = remember(uri) {
            EditorSource.Custom(
                key = uri.toString(),
                displayName = name,
                load = {
                    withContext(Dispatchers.IO) {
                        runCatching {
                            // Unknown size: read up to the limit, then read-only.
                            val buffer = java.io.ByteArrayOutputStream()
                            val chunk = ByteArray(64 * 1024)
                            val stream = contentResolver.openInputStream(uri) ?: error(getString(R.string.browser_text_cant_read))
                            stream.use { input ->
                                while (buffer.size() <= MAX_EDITOR_BYTES) {
                                    val n = input.read(chunk)
                                    if (n <= 0) break
                                    buffer.write(chunk, 0, n)
                                }
                            }
                            val all = buffer.toByteArray()
                            val truncated = all.size > MAX_EDITOR_BYTES
                            val bytes = if (truncated) all.copyOf(MAX_EDITOR_BYTES) else all
                            val utf8 = truncated || runCatching {
                                Charsets.UTF_8.newDecoder()
                                    .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                                    .decode(java.nio.ByteBuffer.wrap(bytes))
                            }.isSuccess
                            EditorLoaded(
                                String(bytes, Charsets.UTF_8),
                                if (truncated) maxOf(size, all.size.toLong()) else bytes.size.toLong(),
                                truncated = truncated,
                                writable = canWrite && !truncated && utf8,
                                notUtf8 = !utf8,
                            )
                        }.getOrElse { EditorLoaded("", 0, false, false, it.message ?: getString(R.string.browser_text_cant_read)) }
                    }
                },
                save = if (canWrite) {
                    { text ->
                        withContext(Dispatchers.IO) {
                            runCatching {
                                // Kept, so a save that fails partway puts the old text back.
                                val old = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                                try {
                                    contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray(Charsets.UTF_8)) }
                                        ?: error(getString(R.string.browser_text_cant_write))
                                } catch (e: Exception) {
                                    if (old != null) runCatching { contentResolver.openOutputStream(uri, "wt")?.use { it.write(old) } }
                                    throw e
                                }
                                Unit
                            }
                        }
                    }
                } else {
                    null
                },
            )
        }
        SharedFileEditorDialog(
            source = source,
            initialHtmlPreview = html,
            onOpenWith = { openLinkWith(uri) },
            onShare = { shareLink(uri) },
            lineMode = lineEditorOn(),
            onLineModeChange = ::setLineEditor,
            onDismiss = { finish() },
        )
    }

    @androidx.compose.runtime.Composable
    private fun lineEditorOn(): Boolean = DataGraph.get(this).settings.settings.collectAsState(initial = null).value?.lineEditor ?: false

    private fun setLineEditor(on: Boolean) {
        lifecycleScope.launch { DataGraph.get(this@TextViewerActivity).settings.update { it.copy(lineEditor = on) } }
    }

    // Opening for read and write tells if writing is allowed.
    private fun canWriteTo(uri: Uri): Boolean = runCatching {
        contentResolver.openFileDescriptor(uri, "rw")?.use { true } ?: false
    }.getOrDefault(false)

    private fun nameAndSize(uri: Uri): Pair<String, Long> {
        var name = uri.lastPathSegment?.substringAfterLast('/') ?: "text.txt"
        var size = -1L
        runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    c.getString(0)?.let { name = it }
                    if (!c.isNull(1)) size = c.getLong(1)
                }
            }
        }
        return name to size
    }

    private fun openLinkWith(uri: Uri) {
        val view = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, contentResolver.getType(uri) ?: "text/plain")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        runCatching { startActivity(Intent.createChooser(view, null)) }
    }

    private fun shareLink(uri: Uri) {
        val send = Intent(Intent.ACTION_SEND)
            .setType(contentResolver.getType(uri) ?: "text/plain")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .apply { clipData = ClipData.newRawUri(null, uri) }
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        runCatching { startActivity(Intent.createChooser(send, null)) }
    }

    private companion object {
        const val STATE_PATH = "text_viewer_path"
    }
}
