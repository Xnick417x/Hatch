package io.github.xnick417x.hatch.feature.browser

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import io.github.xnick417x.hatch.data.DataGraph
import io.github.xnick417x.hatch.data.ThemeMode
import io.github.xnick417x.hatch.files.FileKind
import io.github.xnick417x.hatch.files.FileOperation
import io.github.xnick417x.hatch.files.FilesGraph
import io.github.xnick417x.hatch.ui.theme.HatchZipTheme
import io.github.xnick417x.hatch.ui.theme.LocalResolvedTheme
import io.github.xnick417x.hatch.ui.theme.ThemeChoice
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

// The media viewer as its own screen.
object MediaViewerLauncher {
    internal data class Request(val items: List<MediaEntry>, val index: Int, val canDelete: Boolean)

    // Thousands of photos don't fit an Intent; they wait here.
    private val pending = ConcurrentHashMap<String, Request>()

    internal fun open(context: Context, items: List<MediaEntry>, index: Int, canDelete: Boolean) {
        if (items.isEmpty()) return
        val token = UUID.randomUUID().toString()
        pending[token] = Request(items, index.coerceIn(0, items.lastIndex), canDelete)
        // Songs get their own player screen; photos and videos the viewer.
        val screen = if (items.all { it.kind == FileKind.AUDIO }) AudioPlayerActivity::class.java else MediaViewerActivity::class.java
        val intent = Intent(context, screen).putExtra(EXTRA_TOKEN, token)
        if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    internal fun take(token: String?): Request? = token?.let { pending.remove(it) }

    // Kept again for a recreated screen, read back with the token.
    internal fun keep(request: Request): String = UUID.randomUUID().toString().also { pending[it] = request }

    internal const val EXTRA_TOKEN = "io.github.xnick417x.hatch.media.TOKEN"

    // Real path behind another app's link, when it can be told.
    @Volatile var realPathOf: ((Context, android.net.Uri) -> String?)? = null
}

// Hatch Photo & Video Viewer, also offered to other apps.
class MediaViewerActivity : ComponentActivity() {
    private var request: MediaViewerLauncher.Request? = null
    private var savedToken: String? = null

    // Android's own delete prompt for a media library item.
    private var systemDeleting: String? = null
    private val systemDelete = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == RESULT_OK) systemDeleting?.let(::removeDeleted)
        systemDeleting = null
    }

    // What the viewer swipes through, without the ones deleted here.
    private var items by mutableStateOf<List<MediaEntry>>(emptyList())
    private var pager: PagerState? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        request = MediaViewerLauncher.take(savedInstanceState?.getString(STATE_TOKEN))
            ?: MediaViewerLauncher.take(intent?.getStringExtra(MediaViewerLauncher.EXTRA_TOKEN))
            ?: fromOtherApp(intent)
        val req = request
        if (req == null) {
            finish()
            return
        }
        if (req.items.size == 1 && openSvgInstead(req.items[0])) return
        items = req.items
        systemDeleting = savedInstanceState?.getString(STATE_DELETING)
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
                    // The viewer is dark whatever the theme, so the bars always draw light.
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
                        navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
                    )
                    onDispose {}
                }
                val pagerState = rememberPagerState(req.index) { items.size }
                pager = pagerState
                var deleteTarget by remember { mutableStateOf<String?>(null) }
                MediaViewer(
                    items = items,
                    pagerState = pagerState,
                    canDelete = req.canDelete,
                    onOpenWith = ::openWith,
                    onShare = ::share,
                    onDelete = { deleteTarget = it },
                    onDismiss = ::finish,
                )
                deleteTarget?.let { path ->
                    // Another app's file can't be trashed, so always ask.
                    if (isContentSource(path)) {
                        AlertDialog(
                            onDismissRequest = { deleteTarget = null },
                            title = { Text(stringResource(R.string.media_delete_permanent_title)) },
                            text = { Text(stringResource(R.string.media_delete_permanent_body, items.firstOrNull { it.path == path }?.name ?: "")) },
                            confirmButton = {
                                TextButton(onClick = {
                                    deleteTarget = null
                                    askSystemToDelete(Uri.parse(path))
                                }) { Text(stringResource(R.string.browser_delete_confirm)) }
                            },
                            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text(stringResource(R.string.browser_cancel)) } },
                        )
                        return@let
                    }
                    val files = FilesGraph.get(this@MediaViewerActivity)
                    // Where there's no trash, it says delete, since that's what happens.
                    val trashable = s?.useTrash != false && files.trash.supports(path)
                    AlertDialog(
                        onDismissRequest = { deleteTarget = null },
                        title = { Text(stringResource(if (trashable) R.string.browser_trash_confirm else R.string.browser_delete_confirm)) },
                        text = { Text(path.substringAfterLast('/')) },
                        confirmButton = {
                            TextButton(onClick = {
                                files.operations.enqueue(if (trashable) FileOperation.Trash(listOf(path)) else FileOperation.Delete(listOf(path)))
                                deleteTarget = null
                                removeDeleted(path)
                            }) { Text(stringResource(if (trashable) R.string.browser_trash_confirm else R.string.browser_delete_confirm)) }
                        },
                        dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text(stringResource(R.string.browser_cancel)) } },
                    )
                }
            }
        }
    }

    // The newer photo takes the deleted one's place; the last one closes the viewer.
    private fun removeDeleted(path: String) {
        val left = items.filterNot { it.path == path }
        if (left.isEmpty()) {
            finish()
            return
        }
        val page = pageAfterDelete(items, items.indexOfFirst { it.path == path }.coerceAtLeast(0))
        request = request?.copy(items = left, index = page)
        items = left
        pager?.requestScrollToPage(page)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        // Each save replaces the last, so only one is kept.
        MediaViewerLauncher.take(savedToken)
        savedToken = request?.let { MediaViewerLauncher.keep(it) }
        savedToken?.let { outState.putString(STATE_TOKEN, it) }
        outState.putString(STATE_DELETING, systemDeleting)
    }

    // Closed for good: no recreated screen will read the kept list back.
    override fun onDestroy() {
        if (isFinishing) MediaViewerLauncher.take(savedToken)
        super.onDestroy()
    }

    private companion object {
        const val STATE_TOKEN = "media_viewer_token"
        const val STATE_DELETING = "media_viewer_deleting"
    }

    // The photo viewer can't draw SVG; Hatch's HTML viewer can, so it goes there.
    private fun openSvgInstead(entry: MediaEntry): Boolean {
        val uri = intent?.data ?: return false
        val svg = intent.type == "image/svg+xml" || entry.name.endsWith(".svg", ignoreCase = true)
        if (!svg || intent.getStringExtra(MediaViewerLauncher.EXTRA_TOKEN) != null) return false
        val text = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "image/svg+xml")
            .setClass(this, TextViewerActivity::class.java)
            .putExtra(TextViewerLauncher.EXTRA_HTML, true)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (runCatching { startActivity(text) }.isFailure) return false
        finish()
        return true
    }

    private fun fromOtherApp(intent: Intent?): MediaViewerLauncher.Request? {
        val uri = intent?.data ?: return null
        val type = intent.type ?: contentResolver.getType(uri) ?: ""
        val kind = when {
            type.startsWith("image/") -> FileKind.IMAGE
            type.startsWith("video/") -> FileKind.VIDEO
            type.startsWith("audio/") -> FileKind.AUDIO
            else -> return null
        }
        val path = if (uri.scheme == "file") uri.path?.takeIf(::isSharedStoragePath) ?: return null else uri.toString()
        var name = uri.lastPathSegment?.substringAfterLast('/') ?: "file"
        var size = -1L
        var modified = 0L
        if (uri.scheme == "file") {
            val file = java.io.File(path)
            size = file.length()
            modified = file.lastModified()
        }
        if (uri.scheme == "content") {
            runCatching {
                contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        c.getString(0)?.let { name = it }
                        if (!c.isNull(1)) size = c.getLong(1)
                    }
                }
            }
        }
        // Media library items can be deleted with Android's prompt.
        val deletable = uri.authority == android.provider.MediaStore.AUTHORITY
        val shown = if (uri.scheme == "content") runCatching { MediaViewerLauncher.realPathOf?.invoke(this, uri) }.getOrNull() else null
        return MediaViewerLauncher.Request(listOf(MediaEntry(path, name, kind, size, modified, shownPath = shown)), 0, canDelete = deletable)
    }

    private fun askSystemToDelete(uri: Uri) {
        runCatching {
            val sender = android.provider.MediaStore.createDeleteRequest(contentResolver, listOf(uri)).intentSender
            systemDeleting = uri.toString()
            systemDelete.launch(androidx.activity.result.IntentSenderRequest.Builder(sender).build())
        }.onFailure { systemDeleting = null }
    }

    private fun linkFor(path: String): Uri? =
        if (isContentSource(path)) Uri.parse(path) else runCatching { FilesGraph.get(this).opener.uriFor(path) }.getOrNull()

    private fun openWith(path: String) {
        if (!isContentSource(path)) {
            FilesGraph.get(this).opener.openWith(path)
            return
        }
        val uri = Uri.parse(path)
        val view = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, contentResolver.getType(uri) ?: "*/*")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        runCatching { startActivity(Intent.createChooser(view, null)) }
    }

    private fun share(path: String) {
        if (!isContentSource(path)) {
            FilesGraph.get(this).opener.share(listOf(path))
            return
        }
        val uri = linkFor(path) ?: return
        val send = Intent(Intent.ACTION_SEND)
            .setType(contentResolver.getType(uri) ?: "*/*")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .apply { clipData = ClipData.newRawUri(null, uri) }
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        runCatching { startActivity(Intent.createChooser(send, null)) }
    }
}
