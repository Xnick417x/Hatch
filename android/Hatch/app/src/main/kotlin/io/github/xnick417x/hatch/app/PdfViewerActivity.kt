package io.github.xnick417x.hatch.app

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.LruCache
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateDecay
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Pages
import androidx.compose.material.icons.outlined.Print
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.xnick417x.hatch.data.DataGraph
import io.github.xnick417x.hatch.data.ThemeMode
import io.github.xnick417x.hatch.ui.theme.HatchZipTheme
import io.github.xnick417x.hatch.ui.theme.ThemeChoice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

// Hatch's PDF viewer, offered like any other PDF app.
class PdfViewerActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A file:// link must be shared storage, never a private folder.
        val uri = intent?.data?.takeUnless { it.scheme == "file" && !UriResolver.isSharedPath(it.path) }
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
                val dark = io.github.xnick417x.hatch.ui.theme.LocalResolvedTheme.current.dark
                DisposableEffect(dark) {
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
                        navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
                    )
                    onDispose {}
                }
                PdfViewer(uri = uri, nameOf = ::displayName, onShare = ::share, onPrint = ::print, onClose = ::finish)
            }
        }
    }

    private fun displayName(uri: Uri): String = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "PDF"

    // Android's print screen, given the file as it is.
    private fun print(uri: Uri, name: String) {
        val manager = getSystemService(android.print.PrintManager::class.java) ?: return
        val adapter = object : android.print.PrintDocumentAdapter() {
            override fun onLayout(
                oldAttributes: android.print.PrintAttributes?,
                newAttributes: android.print.PrintAttributes?,
                cancellationSignal: android.os.CancellationSignal?,
                callback: LayoutResultCallback,
                extras: Bundle?,
            ) {
                if (cancellationSignal?.isCanceled == true) {
                    callback.onLayoutCancelled()
                    return
                }
                val info = android.print.PrintDocumentInfo.Builder(name)
                    .setContentType(android.print.PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                    .build()
                callback.onLayoutFinished(info, oldAttributes != newAttributes)
            }

            override fun onWrite(
                pages: Array<out android.print.PageRange>?,
                destination: ParcelFileDescriptor,
                cancellationSignal: android.os.CancellationSignal?,
                callback: WriteResultCallback,
            ) {
                val ok = runCatching {
                    contentResolver.openInputStream(uri)?.use { input ->
                        java.io.FileOutputStream(destination.fileDescriptor).use { out -> input.copyTo(out) }
                    } ?: error("unreadable")
                }.isSuccess
                if (ok) callback.onWriteFinished(arrayOf(android.print.PageRange.ALL_PAGES)) else callback.onWriteFailed(null)
            }
        }
        runCatching { manager.print(name, adapter, null) }
    }

    private fun share(uri: Uri) {
        // Another app can't use a file:// link; Hatch's file link stands in.
        val shared = if (uri.scheme == "file") {
            runCatching { androidx.core.content.FileProvider.getUriForFile(this, "$packageName.files", java.io.File(uri.path!!)) }.getOrNull() ?: return
        } else {
            uri
        }
        val send = Intent(Intent.ACTION_SEND)
            .setType("application/pdf")
            .putExtra(Intent.EXTRA_STREAM, shared)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        runCatching { startActivity(Intent.createChooser(send, null)) }
    }
}

// One open PDF; the renderer draws one page at a time, so lock.
private class PdfDocument(private val fd: ParcelFileDescriptor, password: String? = null) {
    // A password can only be passed to Android's renderer from Android 15 on.
    private val renderer = if (password != null && android.os.Build.VERSION.SDK_INT >= 35) {
        PdfRenderer(fd, android.graphics.pdf.LoadParams.Builder().setPassword(password).build())
    } else {
        PdfRenderer(fd)
    }
    private val lock = Mutex()
    @Volatile private var closed = false
    val pageCount: Int = renderer.pageCount

    // Page aspect ratios, read once so the list can lay out early.
    val ratios: List<Float> = try {
        List(pageCount) { i ->
            renderer.openPage(i).use { p -> if (p.height > 0 && p.width > 0) p.width.toFloat() / p.height else 0.75f }
        }
    } catch (e: Exception) {
        runCatching { renderer.close() }
        throw e
    }

    suspend fun render(index: Int, widthPx: Int): Bitmap = lock.withLock {
        withContext(Dispatchers.IO) {
            if (closed) throw kotlinx.coroutines.CancellationException("closed")
            renderer.openPage(index).use { page ->
                // Large zooms are capped so one page never needs more than about 64 MB.
                val maxPixels = 16_000_000f
                var w = widthPx.coerceIn(1, 4096)
                var h = (w / ratios[index]).toInt().coerceAtLeast(1)
                if (w.toFloat() * h > maxPixels) {
                    val scale = kotlin.math.sqrt(maxPixels / (w.toFloat() * h))
                    w = (w * scale).toInt().coerceAtLeast(1)
                    h = (h * scale).toInt().coerceAtLeast(1)
                }
                Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { bmp ->
                    bmp.eraseColor(Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                }
            }
        }
    }

    // Waits for a page still being drawn, so the renderer is never closed under it.
    fun close() {
        closed = true
        closeScope.launch {
            lock.withLock {
                runCatching { renderer.close() }
                runCatching { fd.close() }
            }
        }
    }

    private companion object {
        val closeScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)
    }
}

private sealed interface PdfLoad {
    data object Loading : PdfLoad
    data class Ready(val doc: PdfDocument) : PdfLoad
    data class Failed(val message: Int) : PdfLoad

    // Locked; [wrong] after a password that didn't open it.
    data class NeedsPassword(val wrong: Boolean) : PdfLoad
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PdfViewer(uri: Uri?, nameOf: (Uri) -> String, onShare: (Uri) -> Unit, onPrint: (Uri, String) -> Unit, onClose: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var load by remember { mutableStateOf<PdfLoad>(PdfLoad.Loading) }
    var password by remember { mutableStateOf<String?>(null) }
    val title by androidx.compose.runtime.produceState(uri?.lastPathSegment?.substringAfterLast('/') ?: "PDF", uri) {
        value = withContext(Dispatchers.IO) { uri?.let(nameOf) ?: "PDF" }
    }
    LaunchedEffect(uri, password) {
        load = PdfLoad.Loading
        val caller = coroutineContext[kotlinx.coroutines.Job]
        // A PDF that opens after the screen left is closed, not leaked.
        val opened = withContext(Dispatchers.IO + kotlinx.coroutines.NonCancellable) {
            if (uri == null) return@withContext PdfLoad.Failed(R.string.pdf_cannot_open)
            val fd = try {
                context.contentResolver.openFileDescriptor(uri, "r")
            } catch (_: Exception) {
                null
            } ?: return@withContext PdfLoad.Failed(R.string.pdf_cannot_open)
            val result = try {
                PdfLoad.Ready(PdfDocument(fd, password))
            } catch (_: SecurityException) {
                runCatching { fd.close() }
                // Locked: Android 15+ opens it with its password, older can't.
                if (android.os.Build.VERSION.SDK_INT >= 35) PdfLoad.NeedsPassword(wrong = password != null) else PdfLoad.Failed(R.string.pdf_protected)
            } catch (_: Exception) {
                runCatching { fd.close() }
                PdfLoad.Failed(R.string.pdf_damaged)
            }
            if (caller?.isActive == false) {
                (result as? PdfLoad.Ready)?.doc?.close()
                return@withContext null
            }
            result
        } ?: return@LaunchedEffect
        load = opened
    }
    DisposableEffect(load) {
        val current = load
        onDispose { if (current is PdfLoad.Ready) current.doc.close() }
    }

    var night by remember { mutableStateOf(false) }
    var askPage by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val pageCount = (load as? PdfLoad.Ready)?.doc?.pageCount ?: 0
    val currentPage by remember { derivedStateOf { listState.firstVisibleItemIndex + 1 } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                        if (pageCount > 0) {
                            Text(
                                stringResource(R.string.pdf_page_of, currentPage, pageCount),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.pdf_close))
                    }
                },
                actions = {
                    if (pageCount > 1) {
                        IconButton(onClick = { askPage = true }) {
                            Icon(Icons.Outlined.Pages, contentDescription = stringResource(R.string.pdf_go_to_page))
                        }
                    }
                    IconButton(onClick = { night = !night }) {
                        Icon(
                            if (night) Icons.Outlined.LightMode else Icons.Outlined.DarkMode,
                            contentDescription = stringResource(if (night) R.string.pdf_day else R.string.pdf_night),
                        )
                    }
                    if (uri != null && load is PdfLoad.Ready) {
                        IconButton(onClick = { onPrint(uri, title) }) {
                            Icon(Icons.Outlined.Print, contentDescription = stringResource(R.string.pdf_print))
                        }
                    }
                    if (uri != null && load is PdfLoad.Ready) {
                        IconButton(onClick = { onShare(uri) }) {
                            Icon(Icons.Outlined.Share, contentDescription = stringResource(R.string.pdf_share))
                        }
                    }
                },
            )
        },
    ) { padding ->
        Box(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
            contentAlignment = Alignment.Center,
        ) {
            when (val current = load) {
                PdfLoad.Loading -> CircularProgressIndicator()
                is PdfLoad.NeedsPassword -> PdfPasswordPrompt(wrong = current.wrong, onOpen = { password = it })
                is PdfLoad.Failed -> Text(
                    stringResource(current.message),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(32.dp),
                )
                is PdfLoad.Ready -> PdfPages(current.doc, listState, night)
            }
        }
    }

    if (askPage && pageCount > 0) {
        var text by remember { mutableStateOf("") }
        val target = text.toIntOrNull()?.takeIf { it in 1..pageCount }
        AlertDialog(
            onDismissRequest = { askPage = false },
            title = { Text(stringResource(R.string.pdf_go_to_page)) },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { v -> text = v.filter { it.isDigit() }.take(6) },
                    label = { Text(stringResource(R.string.pdf_page_range, pageCount)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = target != null,
                    onClick = {
                        askPage = false
                        target?.let { scope.launch { listState.scrollToItem(it - 1) } }
                    },
                ) { Text(stringResource(R.string.pdf_go)) }
            },
            dismissButton = { TextButton(onClick = { askPage = false }) { Text(stringResource(R.string.pdf_cancel)) } },
        )
    }
}

private val InvertColors = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            -1f, 0f, 0f, 0f, 255f,
            0f, -1f, 0f, 0f, 255f,
            0f, 0f, -1f, 0f, 255f,
            0f, 0f, 0f, 1f, 0f,
        ),
    ),
)

// Pages scale as one view, redrawn sharp once zoom settles.
@Composable
private fun PdfPages(doc: PdfDocument, listState: androidx.compose.foundation.lazy.LazyListState, night: Boolean) {
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    var settledZoom by remember { mutableFloatStateOf(1f) }
    LaunchedEffect(zoom) {
        delay(200)
        settledZoom = zoom
    }
    val scope = rememberCoroutineScope()
    val cache = remember(doc) {
        val maxKb = (Runtime.getRuntime().maxMemory() / 1024 / 6).toInt()
        object : LruCache<Pair<Int, Int>, Bitmap>(maxKb) {
            override fun sizeOf(key: Pair<Int, Int>, value: Bitmap) = value.byteCount / 1024
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
        val density = LocalDensity.current
        val w = with(density) { maxWidth.toPx() }
        val h = with(density) { maxHeight.toPx() }
        val renderWidth = (w * settledZoom).toInt()

        // Pans by delta at zoom z; what's left over scrolls the list.
        fun moveBy(delta: androidx.compose.ui.geometry.Offset, z: Float) {
            val minX = w * (1f - z)
            val minY = h * (1f - z)
            val x = (pan.x + delta.x).coerceIn(minX, 0f)
            val wantY = pan.y + delta.y
            val y = wantY.coerceIn(minY, 0f)
            pan = androidx.compose.ui.geometry.Offset(x, y)
            val overflow = wantY - y
            if (overflow != 0f) listState.dispatchRawDelta(-overflow / z)
        }

        // Zooms to [target], keeping the point under [at] still.
        fun zoomTo(target: Float, at: androidx.compose.ui.geometry.Offset, extraPan: androidx.compose.ui.geometry.Offset = androidx.compose.ui.geometry.Offset.Zero) {
            val next = target.coerceIn(1f, 5f)
            val contentX = (at.x - pan.x) / zoom
            val contentY = (at.y - pan.y) / zoom
            val wanted = androidx.compose.ui.geometry.Offset(at.x - contentX * next, at.y - contentY * next) + extraPan
            zoom = next
            moveBy(wanted - pan, next)
        }

        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(w, h) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        val tracker = androidx.compose.ui.input.pointer.util.VelocityTracker()
                        var dragging = false
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val pressed = event.changes.count { it.pressed }
                            if (pressed >= 2) {
                                dragging = false
                                zoomTo(zoom * event.calculateZoom(), event.calculateCentroid(useCurrent = true), event.calculatePan())
                                event.changes.forEach { it.consume() }
                            } else if (pressed == 1 && zoom > 1.01f) {
                                // Zoomed in, one finger pans; at 1x the list scrolls.
                                val change = event.changes.first { it.pressed }
                                tracker.addPosition(change.uptimeMillis, change.position)
                                moveBy(change.positionChange(), zoom)
                                change.consume()
                                dragging = true
                            }
                        } while (event.changes.any { it.pressed })
                        if (dragging) {
                            val velocity = tracker.calculateVelocity()
                            scope.launch {
                                var last = androidx.compose.ui.geometry.Offset.Zero
                                val decay = androidx.compose.animation.core.AnimationState(
                                    typeConverter = androidx.compose.ui.geometry.Offset.VectorConverter,
                                    initialValue = androidx.compose.ui.geometry.Offset.Zero,
                                    initialVelocity = androidx.compose.ui.geometry.Offset(velocity.x, velocity.y),
                                )
                                decay.animateDecay(androidx.compose.animation.core.exponentialDecay()) {
                                    moveBy(value - last, zoom)
                                    last = value
                                }
                            }
                        }
                    }
                }
                .pointerInput(w, h) {
                    detectTapGestures(onDoubleTap = { at ->
                        val target = if (zoom > 1.2f) 1f else 2.5f
                        scope.launch {
                            val from = zoom
                            androidx.compose.animation.core.animate(from, target, animationSpec = androidx.compose.animation.core.tween(180)) { v, _ ->
                                zoomTo(v, at)
                            }
                        }
                    })
                },
        ) {
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                userScrollEnabled = zoom <= 1.01f,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0f)
                        scaleX = zoom
                        scaleY = zoom
                        translationX = pan.x
                        translationY = pan.y
                    },
            ) {
                items(doc.pageCount) { index ->
                    var bitmap by remember(index) { mutableStateOf(cache.get(index to renderWidth)) }
                    LaunchedEffect(index, renderWidth) {
                        cache.get(index to renderWidth)?.let {
                            bitmap = it
                            return@LaunchedEffect
                        }
                        val drawn = runCatching { doc.render(index, renderWidth) }.getOrNull() ?: return@LaunchedEffect
                        cache.put(index to renderWidth, drawn)
                        bitmap = drawn
                    }
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp)
                            .aspectRatio(doc.ratios[index])
                            .background(androidx.compose.ui.graphics.Color.White),
                    ) {
                        bitmap?.let { bmp ->
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = null,
                                contentScale = ContentScale.FillWidth,
                                colorFilter = if (night) InvertColors else null,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PdfPasswordPrompt(wrong: Boolean, onOpen: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    Column(
        modifier = Modifier.padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(R.string.pdf_password_needed), style = MaterialTheme.typography.bodyLarge)
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            label = { Text(stringResource(R.string.pdf_password)) },
            singleLine = true,
            isError = wrong,
            supportingText = if (wrong) ({ Text(stringResource(R.string.pdf_password_wrong)) }) else null,
            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
        )
        TextButton(enabled = text.isNotEmpty(), onClick = { onOpen(text) }) { Text(stringResource(R.string.pdf_open)) }
    }
}

