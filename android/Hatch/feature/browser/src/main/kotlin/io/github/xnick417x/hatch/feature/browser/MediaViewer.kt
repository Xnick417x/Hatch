package io.github.xnick417x.hatch.feature.browser

import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.view.Surface
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.AspectRatio
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Forward10
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.RepeatOne
import androidx.compose.material.icons.outlined.Replay10
import androidx.compose.material.icons.outlined.RotateLeft
import androidx.compose.material.icons.outlined.RotateRight
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Slideshow
import androidx.compose.material.icons.outlined.Wallpaper
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import coil3.compose.SubcomposeAsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.size.Size
import io.github.xnick417x.hatch.files.FileItem
import io.github.xnick417x.hatch.files.FileKind
import io.github.xnick417x.hatch.files.mimeTypeOf
import io.github.xnick417x.hatch.ui.components.rememberFormats
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val MediaCanvas = Color(0xFF0E0E12)
private val MediaScrimStrong = Color(0xCC0E0E12)
private val MediaScrimMid = Color(0x880E0E12)
private val MediaPlaybackSpeeds = listOf(0.5f, 1f, 1.25f, 1.5f, 2f)

// An item shown inside the built-in image, video, and audio viewer.
internal data class MediaEntry(
    val path: String,
    val name: String,
    val kind: FileKind,
    val size: Long,
    val lastModified: Long,
    // A shared file's real location, shown in details.
    val shownPath: String? = null,
)

internal fun isViewableMedia(item: FileItem): Boolean =
    !item.isDirectory && (item.kind == FileKind.IMAGE || item.kind == FileKind.VIDEO || item.kind == FileKind.AUDIO)

// Builds the swipe playlist from sibling files in sort order.
internal fun mediaPlaylistFor(target: FileItem, folderItems: List<FileItem>): Pair<List<MediaEntry>, Int> {
    val allowedKinds = if (target.kind == FileKind.AUDIO) {
        setOf(FileKind.AUDIO)
    } else {
        setOf(FileKind.IMAGE, FileKind.VIDEO)
    }
    val siblings = folderItems
        .filter { !it.isDirectory && it.kind in allowedKinds }
        .map { MediaEntry(it.path, it.name, it.kind, it.size, it.lastModified) }
    val existingIndex = siblings.indexOfFirst { it.path == target.path }
    if (existingIndex >= 0) return siblings to existingIndex
    return listOf(MediaEntry(target.path, target.name, target.kind, target.size, target.lastModified)) to 0
}

// Formats milliseconds into mm:ss or h:mm:ss for media scrubbing bars.
internal fun formatMediaDuration(millis: Long): String {
    val totalSeconds = (millis.coerceAtLeast(0L)) / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
}

private data class MediaDetails(
    val width: Int? = null,
    val height: Int? = null,
    val durationMs: Long? = null,
    val bitrateKbps: Int? = null,
    val artist: String? = null,
    val album: String? = null,
    val trackTitle: String? = null,
    val albumArt: ImageBitmap? = null,
)

private fun loadMediaDetails(context: android.content.Context, entry: MediaEntry): MediaDetails = runCatching {
    when (entry.kind) {
        FileKind.IMAGE -> {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            if (isContentSource(entry.path)) {
                context.contentResolver.openInputStream(android.net.Uri.parse(entry.path))?.use { BitmapFactory.decodeStream(it, null, opts) }
            } else {
                BitmapFactory.decodeFile(entry.path, opts)
            }
            MediaDetails(
                width = opts.outWidth.takeIf { it > 0 },
                height = opts.outHeight.takeIf { it > 0 },
            )
        }
        FileKind.VIDEO, FileKind.AUDIO -> {
            val retriever = MediaMetadataRetriever()
            try {
                if (isContentSource(entry.path)) retriever.setDataSource(context, android.net.Uri.parse(entry.path)) else retriever.setDataSource(entry.path)
                val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
                val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
                val rot = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                val swapped = rot == 90 || rot == 270
                val dur = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                val bitrate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull()?.div(1000)
                val artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)?.takeIf { it.isNotBlank() }
                val album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)?.takeIf { it.isNotBlank() }
                val title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() }
                val art = if (entry.kind == FileKind.AUDIO) {
                    retriever.embeddedPicture?.let { bytes ->
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                    }
                } else {
                    null
                }
                MediaDetails(
                    width = if (swapped) h else w,
                    height = if (swapped) w else h,
                    durationMs = dur,
                    bitrateKbps = bitrate,
                    artist = artist,
                    album = album,
                    trackTitle = title,
                    albumArt = art,
                )
            } finally {
                runCatching { retriever.release() }
            }
        }
        else -> MediaDetails()
    }
}.getOrDefault(MediaDetails())

// The page to show once [index] is deleted: the newer one, or the other at the end.
internal fun pageAfterDelete(items: List<MediaEntry>, index: Int): Int {
    val newestFirst = items.first().lastModified > items.last().lastModified &&
        items.zipWithNext().all { (a, b) -> a.lastModified >= b.lastModified }
    return (if (newestFirst) index - 1 else index).coerceIn(0, maxOf(items.size - 2, 0))
}

// Full-screen image, video and audio viewer with swiping.
@Composable
internal fun MediaViewer(
    items: List<MediaEntry>,
    pagerState: PagerState,
    canDelete: Boolean,
    onOpenWith: (String) -> Unit,
    onShare: (String) -> Unit,
    onDelete: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    if (items.isEmpty()) {
        onDismiss()
        return
    }
    val current = items[pagerState.currentPage.coerceIn(0, items.lastIndex)]
    val formats = rememberFormats()

    var chromeVisible by remember { mutableStateOf(true) }
    var imageZoomed by remember { mutableStateOf(false) }
    var imageRotation by remember(current.path) { mutableFloatStateOf(0f) }
    val rotationScope = androidx.compose.runtime.rememberCoroutineScope()
    var savingRotation by remember { mutableStateOf(false) }
    var fillScreen by remember(current.path) { mutableStateOf(false) }
    var resetSignal by remember(current.path) { mutableIntStateOf(0) }
    var menuOpen by remember { mutableStateOf(false) }
    var showDetails by remember { mutableStateOf(false) }
    var details by remember(current.path) { mutableStateOf<MediaDetails?>(null) }
    var slideshow by remember { mutableStateOf(false) }
    var savedRotationTick by remember { mutableIntStateOf(0) }
    val context = LocalContext.current
    val canSaveRotation = canDelete && !isContentSource(current.path) && current.kind == FileKind.IMAGE && isJpeg(current.name) &&
        (imageRotation.roundToInt() % 360) != 0
    val canEdit = remember(current.path, current.kind) { canEditMedia(context, current) }

    // A slideshow keeps the screen on, and stops when Hatch goes to the background.
    val slideView = androidx.compose.ui.platform.LocalView.current
    DisposableEffect(slideshow) {
        slideView.keepScreenOn = slideshow
        onDispose { slideView.keepScreenOn = false }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { slideshow = false }

    // Next photo every few seconds; stops at the last photo.
    LaunchedEffect(slideshow) {
        if (!slideshow) return@LaunchedEffect
        chromeVisible = false
        while (slideshow) {
            delay(SLIDESHOW_MS)
            val next = (pagerState.currentPage + 1 until items.size).firstOrNull { items[it].kind == FileKind.IMAGE }
            if (next == null) {
                slideshow = false
            } else {
                pagerState.animateScrollToPage(next)
            }
        }
    }

    LaunchedEffect(current.path) {
        imageZoomed = false
        details = withContext(Dispatchers.IO) { loadMediaDetails(context, current) }
    }

    run {
        BackHandler { onDismiss() }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MediaCanvas),
        ) {
            HorizontalPager(
                state = pagerState,
                key = { items[it].path },
                userScrollEnabled = !imageZoomed,
                modifier = Modifier.fillMaxSize(),
            ) { page ->
                val entry = items[page]
                val activePage = page == pagerState.currentPage
                when (entry.kind) {
                    FileKind.IMAGE -> ZoomableImagePage(
                        entry = entry,
                        rotationDegrees = if (activePage) imageRotation else 0f,
                        fillScreen = if (activePage) fillScreen else false,
                        resetSignal = if (activePage) resetSignal else 0,
                        onZoomChanged = { zoomed -> if (activePage) imageZoomed = zoomed },
                        onToggleChrome = {
                            if (slideshow) slideshow = false else chromeVisible = !chromeVisible
                        },
                        onOpenWith = { onOpenWith(entry.path) },
                        reloadKey = savedRotationTick,
                    )
                    FileKind.VIDEO -> VideoPlayerPage(
                        entry = entry,
                        active = activePage,
                        fillScreen = if (activePage) fillScreen else false,
                        controlsVisible = chromeVisible,
                        onToggleControls = { chromeVisible = !chromeVisible },
                        onToggleFill = { fillScreen = !fillScreen },
                        onControlsVisibilityChanged = { chromeVisible = it },
                        onOpenWith = { onOpenWith(entry.path) },
                    )
                    FileKind.AUDIO -> AudioPlayerPage(
                        entry = entry,
                        active = activePage,
                        details = if (activePage) details else null,
                        onOpenWith = { onOpenWith(entry.path) },
                    )
                    else -> MediaErrorCard(entry.name, onOpenWith = { onOpenWith(entry.path) })
                }
            }

            AnimatedVisibility(
                visible = chromeVisible || current.kind == FileKind.AUDIO,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.TopCenter),
            ) {
                MediaTopBar(
                    entry = current,
                    position = pagerState.currentPage + 1,
                    total = items.size,
                    details = details,
                    sizeText = formats.shortSize(current.size),
                    menuOpen = menuOpen,
                    canDelete = canDelete,
                    fillScreen = fillScreen,
                    isRotatedOrZoomed = current.kind == FileKind.IMAGE && (imageZoomed || (imageRotation.roundToInt() % 360) != 0),
                    onBack = onDismiss,
                    onToggleMenu = { menuOpen = it },
                    onOpenWith = { onOpenWith(current.path) },
                    onShare = { onShare(current.path) },
                    onShowDetails = { showDetails = true },
                    onToggleFill = { fillScreen = !fillScreen },
                    onResetView = {
                        imageRotation = 0f
                        fillScreen = false
                        resetSignal++
                    },
                    onDelete = { onDelete(current.path) },
                    onSlideshow = if (current.kind == FileKind.IMAGE && items.count { it.kind == FileKind.IMAGE } > 1) {
                        { slideshow = true }
                    } else {
                        null
                    },
                    onSetAs = if (current.kind == FileKind.IMAGE) {
                        { setImageAs(context, current) }
                    } else {
                        null
                    },
                    onEdit = if (canEdit) {
                        { editMedia(context, current) }
                    } else {
                        null
                    },
                )
            }

            if (current.kind == FileKind.IMAGE) {
                AnimatedVisibility(
                    visible = chromeVisible,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier.align(Alignment.BottomCenter),
                ) {
                    ImageBottomBar(
                        fillScreen = fillScreen,
                        canReset = imageZoomed || (imageRotation.roundToInt() % 360) != 0 || fillScreen,
                        canDelete = canDelete,
                        onRotateLeft = { imageRotation -= 90f },
                        onRotateRight = { imageRotation += 90f },
                        onSaveRotation = if (canSaveRotation) {
                            {
                                // Written in the background, so the screen doesn't stall on a large photo.
                                if (!savingRotation) {
                                    savingRotation = true
                                    val path = current.path
                                    val degrees = imageRotation.roundToInt()
                                    rotationScope.launch {
                                        val saved = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { saveJpegRotation(path, degrees) }
                                        savingRotation = false
                                        if (saved) {
                                            imageRotation = 0f
                                            savedRotationTick++
                                        }
                                    }
                                }
                            }
                        } else {
                            null
                        },
                        onToggleFill = { fillScreen = !fillScreen },
                        onReset = {
                            imageRotation = 0f
                            fillScreen = false
                            resetSignal++
                        },
                        onShare = { onShare(current.path) },
                        onDelete = { onDelete(current.path) },
                    )
                }
            }
        }
    }

    if (showDetails) {
        ModalBottomSheet(
            onDismissRequest = { showDetails = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            MediaDetailsSheet(
                entry = current,
                details = details,
                sizeText = formats.shortSize(current.size),
                dateText = formats.date(current.lastModified),
                onOpenWith = {
                    showDetails = false
                    onOpenWith(current.path)
                },
                onClose = { showDetails = false },
            )
        }
    }
}

@Composable
private fun MediaTopBar(
    entry: MediaEntry,
    position: Int,
    total: Int,
    details: MediaDetails?,
    sizeText: String,
    menuOpen: Boolean,
    canDelete: Boolean,
    fillScreen: Boolean,
    isRotatedOrZoomed: Boolean,
    onBack: () -> Unit,
    onToggleMenu: (Boolean) -> Unit,
    onOpenWith: () -> Unit,
    onShare: () -> Unit,
    onShowDetails: () -> Unit,
    onToggleFill: () -> Unit,
    onResetView: () -> Unit,
    onDelete: () -> Unit,
    onSlideshow: (() -> Unit)? = null,
    onSetAs: (() -> Unit)? = null,
    onEdit: (() -> Unit)? = null,
) {
    val subtitleParts = buildList {
        if (total > 1) add("$position / $total")
        add(sizeText)
        val w = details?.width
        val h = details?.height
        if (w != null && h != null && w > 0 && h > 0) add("${w}×${h}")
        details?.durationMs?.takeIf { it > 0L }?.let { add(formatMediaDuration(it)) }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(MediaScrimStrong, MediaScrimMid, Color.Transparent)))
            .statusBarsPadding()
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(
                Icons.AutoMirrored.Outlined.ArrowBack,
                contentDescription = stringResource(R.string.browser_back),
                tint = Color.White,
            )
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 4.dp),
        ) {
            Text(
                text = entry.name,
                style = MaterialTheme.typography.titleMedium,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
            Text(
                text = subtitleParts.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.78f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (onEdit != null) {
            IconButton(onClick = onEdit) {
                Icon(
                    Icons.Outlined.Edit,
                    contentDescription = stringResource(R.string.browser_media_edit),
                    tint = Color.White,
                )
            }
        }
        IconButton(onClick = onShowDetails) {
            Icon(
                Icons.Outlined.Info,
                contentDescription = stringResource(R.string.browser_media_info),
                tint = Color.White,
            )
        }
        Box {
            IconButton(onClick = { onToggleMenu(true) }) {
                Icon(
                    Icons.Outlined.MoreVert,
                    contentDescription = stringResource(R.string.browser_more),
                    tint = Color.White,
                )
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { onToggleMenu(false) }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.browser_open_with)) },
                    leadingIcon = { Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null) },
                    onClick = {
                        onToggleMenu(false)
                        onOpenWith()
                    },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.browser_share)) },
                    leadingIcon = { Icon(Icons.Outlined.Share, contentDescription = null) },
                    onClick = {
                        onToggleMenu(false)
                        onShare()
                    },
                )
                if (entry.kind == FileKind.IMAGE || entry.kind == FileKind.VIDEO) {
                    DropdownMenuItem(
                        text = {
                            Text(
                                stringResource(
                                    if (fillScreen) R.string.browser_media_fit else R.string.browser_media_fill,
                                ),
                            )
                        },
                        leadingIcon = { Icon(Icons.Outlined.AspectRatio, contentDescription = null) },
                        onClick = {
                            onToggleMenu(false)
                            onToggleFill()
                        },
                    )
                }
                if (onSlideshow != null) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.browser_media_slideshow)) },
                        leadingIcon = { Icon(Icons.Outlined.Slideshow, contentDescription = null) },
                        onClick = {
                            onToggleMenu(false)
                            onSlideshow()
                        },
                    )
                }
                if (onSetAs != null) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.browser_media_set_as)) },
                        leadingIcon = { Icon(Icons.Outlined.Wallpaper, contentDescription = null) },
                        onClick = {
                            onToggleMenu(false)
                            onSetAs()
                        },
                    )
                }
                if (isRotatedOrZoomed) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.browser_media_reset)) },
                        leadingIcon = { Icon(Icons.Outlined.Refresh, contentDescription = null) },
                        onClick = {
                            onToggleMenu(false)
                            onResetView()
                        },
                    )
                }
                if (canDelete) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.browser_delete)) },
                        leadingIcon = { Icon(Icons.Outlined.Delete, contentDescription = null) },
                        onClick = {
                            onToggleMenu(false)
                            onDelete()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun ImageBottomBar(
    fillScreen: Boolean,
    canReset: Boolean,
    canDelete: Boolean,
    onRotateLeft: () -> Unit,
    onRotateRight: () -> Unit,
    onToggleFill: () -> Unit,
    onReset: () -> Unit,
    onSaveRotation: (() -> Unit)? = null,
    onShare: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, MediaScrimMid, MediaScrimStrong)))
            .navigationBarsPadding()
            .padding(horizontal = 12.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onRotateLeft) {
            Icon(Icons.Outlined.RotateLeft, contentDescription = stringResource(R.string.browser_media_rotate_left), tint = Color.White)
        }
        IconButton(onClick = onRotateRight) {
            Icon(Icons.Outlined.RotateRight, contentDescription = stringResource(R.string.browser_media_rotate_right), tint = Color.White)
        }
        if (onSaveRotation != null) {
            IconButton(onClick = onSaveRotation) {
                Icon(Icons.Outlined.Save, contentDescription = stringResource(R.string.browser_media_save_rotation), tint = MaterialTheme.colorScheme.primary)
            }
        }
        IconButton(onClick = onToggleFill) {
            Icon(
                Icons.Outlined.AspectRatio,
                contentDescription = stringResource(if (fillScreen) R.string.browser_media_fit else R.string.browser_media_fill),
                tint = if (fillScreen) MaterialTheme.colorScheme.primary else Color.White,
            )
        }
        if (canReset) {
            IconButton(onClick = onReset) {
                Icon(Icons.Outlined.Refresh, contentDescription = stringResource(R.string.browser_media_reset), tint = Color.White)
            }
        }
        IconButton(onClick = onShare) {
            Icon(Icons.Outlined.Share, contentDescription = stringResource(R.string.browser_share), tint = Color.White)
        }
        if (canDelete) {
            IconButton(onClick = onDelete) {
                Icon(Icons.Outlined.Delete, contentDescription = stringResource(R.string.browser_delete), tint = Color.White)
            }
        }
    }
}

@Composable
private fun ZoomableImagePage(
    entry: MediaEntry,
    rotationDegrees: Float,
    fillScreen: Boolean,
    resetSignal: Int,
    onZoomChanged: (Boolean) -> Unit,
    onToggleChrome: () -> Unit,
    onOpenWith: () -> Unit,
    reloadKey: Int = 0,
) {
    val context = LocalContext.current
    var scale by remember(entry.path, resetSignal) { mutableFloatStateOf(1f) }
    var offset by remember(entry.path, resetSignal) { mutableStateOf(Offset.Zero) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    val animatedRotation by animateFloatAsState(targetValue = rotationDegrees, label = "imageRotation")

    LaunchedEffect(scale) {
        onZoomChanged(scale > 1.02f)
    }

    fun clampOffset(candidate: Offset, currentScale: Float): Offset {
        if (currentScale <= 1f || containerSize == IntSize.Zero) return Offset.Zero
        val maxX = ((containerSize.width * (currentScale - 1f)) / 2f).coerceAtLeast(0f)
        val maxY = ((containerSize.height * (currentScale - 1f)) / 2f).coerceAtLeast(0f)
        return Offset(
            x = candidate.x.coerceIn(-maxX, maxX),
            y = candidate.y.coerceIn(-maxY, maxY),
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { containerSize = it }
            .pointerInput(entry.path, resetSignal) {
                detectTapGestures(
                    onTap = { onToggleChrome() },
                    onDoubleTap = { tap ->
                        if (scale > 1.05f) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            val targetScale = 2.5f
                            val center = Offset(containerSize.width / 2f, containerSize.height / 2f)
                            val delta = (center - tap) * (targetScale - 1f)
                            scale = targetScale
                            offset = clampOffset(delta, targetScale)
                        }
                    },
                )
            }
            .pointerInput(entry.path, resetSignal) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var gestureZooming = false
                    do {
                        val event = awaitPointerEvent()
                        val pressedCount = event.changes.count { it.pressed }
                        val zoomChange = event.calculateZoom()
                        val panChange = event.calculatePan()
                        if (pressedCount >= 2 || gestureZooming) {
                            if (event.calculateCentroidSize(useCurrent = false) > 0f && abs(zoomChange - 1f) > 0.005f) {
                                gestureZooming = true
                            }
                            val nextScale = (scale * zoomChange).coerceIn(1f, 6f)
                            scale = nextScale
                            offset = clampOffset(offset + panChange, nextScale)
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        } else if (scale > 1.02f && panChange != Offset.Zero) {
                            offset = clampOffset(offset + panChange, scale)
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                    if (scale <= 1.02f) {
                        scale = 1f
                        offset = Offset.Zero
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        SubcomposeAsyncImage(
            imageLoader = AnimatedImages.loader(context),
            model = ImageRequest.Builder(context)
                .data(mediaModel(entry.path))
                // A saved rotation changes the file, so reload the image.
                .memoryCacheKey("${entry.path}#$reloadKey")
                .size(Size(4096, 4096))
                // Never upscaled: big animations stutter when redrawn.
                .precision(coil3.size.Precision.INEXACT)
                .crossfade(true)
                .build(),
            contentDescription = entry.name,
            contentScale = if (fillScreen) ContentScale.Crop else ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                    rotationZ = animatedRotation
                },
            loading = {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                }
            },
            error = {
                MediaErrorCard(entry.name, onOpenWith = onOpenWith)
            },
        )
    }
}

// TextureView and MediaPlayer video with clean teardown.
@Composable
private fun VideoPlayerPage(
    entry: MediaEntry,
    active: Boolean,
    fillScreen: Boolean,
    controlsVisible: Boolean,
    onToggleControls: () -> Unit,
    onControlsVisibilityChanged: (Boolean) -> Unit,
    onOpenWith: () -> Unit,
    onToggleFill: () -> Unit = {},
) {
    // Quarter turns applied to the picture, for videos recorded sideways.
    var videoRotation by remember(entry.path) { mutableIntStateOf(0) }
    // The rotation already saved; Save shows while it differs.
    var savedVideoRotation by remember(entry.path) { mutableIntStateOf(0) }
    var savingVideoRotation by remember(entry.path) { mutableStateOf(false) }
    val videoSaveScope = androidx.compose.runtime.rememberCoroutineScope()
    val videoContext = LocalContext.current
    val videoResources = LocalResources.current
    // A late load after switching apps waits instead of playing.
    val videoLifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val canSaveVideoRotation = remember(entry.path) {
        !isContentSource(entry.path) && isRotatableVideo(entry.name) && runCatching { File(entry.path).canWrite() }.getOrDefault(false)
    }
    var lastScrubSeek by remember { mutableLongStateOf(0L) }
    var player by remember(entry.path, active) { mutableStateOf<MediaPlayer?>(null) }
    var surfaceRef by remember(entry.path, active) { mutableStateOf<Surface?>(null) }
    var textureRef by remember(entry.path, active) { mutableStateOf<TextureView?>(null) }
    var prepared by remember(entry.path, active) { mutableStateOf(false) }
    var playing by remember(entry.path, active) { mutableStateOf(false) }
    var durationMs by remember(entry.path, active) { mutableLongStateOf(0L) }
    var positionMs by remember(entry.path, active) { mutableLongStateOf(0L) }
    var scrubbing by remember(entry.path, active) { mutableStateOf(false) }
    var scrubMs by remember(entry.path, active) { mutableLongStateOf(0L) }
    var muted by remember(entry.path) { mutableStateOf(false) }
    var looping by remember(entry.path) { mutableStateOf(false) }
    var speedIndex by remember(entry.path) { mutableIntStateOf(1) }
    var videoWidth by remember(entry.path) { mutableIntStateOf(0) }
    var videoHeight by remember(entry.path) { mutableIntStateOf(0) }
    var errorText by remember(entry.path, active) { mutableStateOf<String?>(null) }
    var touchTick by remember { mutableIntStateOf(0) }
    // A finger on the bar, moving or not, keeps the controls shown.
    var touchingBar by remember(entry.path, active) { mutableStateOf(false) }
    // Set while a touch on the bar paused a playing video.
    var playAfterTouch by remember(entry.path, active) { mutableStateOf(false) }
    val frames = remember(entry.path, active) { FrameScrub(videoContext, entry.path, videoSaveScope) }
    val haptics = LocalHapticFeedback.current
    // The player's listeners outlive this frame; they read the current Fit or Fill.
    val fillNow by androidx.compose.runtime.rememberUpdatedState(fillScreen)

    // Fits or fills the video, sized as it will stand once turned.
    fun applyTextureMatrix(tv: TextureView?, vw: Int, vh: Int, fill: Boolean) {
        val view = tv ?: return
        if (vw <= 0 || vh <= 0 || view.width <= 0 || view.height <= 0) return
        val w = view.width.toFloat()
        val h = view.height.toFloat()
        val sideways = videoRotation % 180 != 0
        val aspect = if (sideways) vh.toFloat() / vw else vw.toFloat() / vh
        val wide = aspect > w / h
        val (dw, dh) = if (wide != fill) w to w / aspect else h * aspect to h
        val m = Matrix()
        if (sideways) m.setScale(dh / w, dw / h, w / 2f, h / 2f) else m.setScale(dw / w, dh / h, w / 2f, h / 2f)
        m.postRotate(videoRotation.toFloat(), w / 2f, h / 2f)
        view.setTransform(m)
    }

    // Back to normal playing, from the frame that is shown.
    fun leaveFrames() {
        if (!frames.active) return
        positionMs = frames.timeMs
        frames.leave()
        touchTick++
    }

    fun holdFrames(): Boolean {
        val mp = player ?: return false
        if (!prepared) return false
        playAfterTouch = false
        if (mp.isPlaying) mp.pause()
        playing = false
        val at = if (frames.active) frames.timeMs else if (scrubbing) scrubMs else positionMs
        scrubbing = false
        frames.enter(mp, at)
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        return true
    }

    // The video waits under a finger, so the bar can't move away from it.
    fun touchBar(down: Boolean) {
        touchingBar = down
        val mp = player ?: return
        if (!prepared) return
        if (down && mp.isPlaying) {
            mp.pause()
            playing = false
            playAfterTouch = true
        } else if (!down && playAfterTouch) {
            playAfterTouch = false
            mp.start()
            playing = true
        }
    }

    fun stepFrames(count: Int) {
        if (frames.step(count)) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }

    fun releasePlayer() {
        frames.leave()
        player?.let { mp ->
            runCatching { if (mp.isPlaying) mp.stop() }
            runCatching { mp.setSurface(null) }
            runCatching { mp.release() }
        }
        player = null
        surfaceRef?.let { runCatching { it.release() } }
        surfaceRef = null
        prepared = false
        playing = false
    }

    fun seekRelative(deltaMs: Long) {
        val mp = player ?: return
        if (!prepared) return
        leaveFrames()
        val next = (mp.currentPosition.toLong() + deltaMs).coerceIn(0L, durationMs.coerceAtLeast(0L))
        seekPlayer(mp, next)
        positionMs = next
        touchTick++
    }

    fun togglePlayPause() {
        val mp = player ?: return
        if (!prepared) return
        leaveFrames()
        if (mp.isPlaying) {
            mp.pause()
            playing = false
        } else {
            mp.start()
            playing = true
        }
        touchTick++
    }

    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        playAfterTouch = false
        player?.let { mp ->
            if (prepared && mp.isPlaying) {
                runCatching { mp.pause() }
                playing = false
            }
        }
    }

    DisposableEffect(entry.path, active) {
        onDispose {
            releasePlayer()
            frames.close()
        }
    }

    LaunchedEffect(fillScreen, videoWidth, videoHeight, textureRef, videoRotation) {
        applyTextureMatrix(textureRef, videoWidth, videoHeight, fillScreen)
    }

    LaunchedEffect(player, prepared, muted, looping, speedIndex) {
        val mp = player ?: return@LaunchedEffect
        if (!prepared) return@LaunchedEffect
        val vol = if (muted) 0f else 1f
        runCatching { mp.setVolume(vol, vol) }
        runCatching { mp.isLooping = looping }
        applyPlaybackSpeed(mp, MediaPlaybackSpeeds[speedIndex])
    }

    LaunchedEffect(player, prepared, playing, scrubbing) {
        while (prepared && playing) {
            if (!scrubbing) {
                player?.let { mp ->
                    positionMs = runCatching { mp.currentPosition.toLong() }.getOrDefault(positionMs)
                }
            }
            delay(250L)
        }
    }

    LaunchedEffect(playing, controlsVisible, touchTick, scrubbing, touchingBar) {
        if (playing && controlsVisible && !scrubbing && !touchingBar) {
            delay(3_500L)
            onControlsVisibilityChanged(false)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MediaCanvas),
        contentAlignment = Alignment.Center,
    ) {
        if (!active) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            return@Box
        }
        if (errorText != null) {
            MediaErrorCard(entry.name, detail = errorText, onOpenWith = onOpenWith)
            return@Box
        }

        AndroidView(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(entry.path) {
                    detectTapGestures(
                        onTap = {
                            touchTick++
                            onToggleControls()
                        },
                        onDoubleTap = { tap ->
                            val third = size.width / 3f
                            when {
                                tap.x < third -> seekRelative(-10_000L)
                                tap.x > third * 2f -> seekRelative(10_000L)
                                else -> togglePlayPause()
                            }
                        },
                    )
                },
            factory = { ctx ->
                TextureView(ctx).apply {
                    val tv = this
                    isOpaque = false
                    textureRef = tv
                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                            releasePlayer()
                            val surface = Surface(st)
                            surfaceRef = surface
                            // Held from the start, so a failed setup still releases it.
                            val mp = MediaPlayer()
                            player = mp
                            try {
                                mp.apply {
                                    setMediaSource(ctx, entry.path)
                                    setSurface(surface)
                                    setOnVideoSizeChangedListener { _, w, h ->
                                        videoWidth = w
                                        videoHeight = h
                                        applyTextureMatrix(tv, w, h, fillNow)
                                    }
                                    setOnPreparedListener { ready ->
                                        prepared = true
                                        durationMs = ready.duration.toLong().coerceAtLeast(0L)
                                        videoWidth = ready.videoWidth
                                        videoHeight = ready.videoHeight
                                        applyTextureMatrix(tv, videoWidth, videoHeight, fillNow)
                                        val vol = if (muted) 0f else 1f
                                        ready.setVolume(vol, vol)
                                        ready.isLooping = looping
                                        if (videoLifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) {
                                            ready.start()
                                            playing = true
                                        }
                                    }
                                    setOnCompletionListener {
                                        if (!looping) {
                                            playing = false
                                            positionMs = durationMs
                                            onControlsVisibilityChanged(true)
                                        }
                                    }
                                    setOnErrorListener { _, what, extra ->
                                        errorText = videoResources.getString(R.string.browser_media_unsupported_video, "$what/$extra")
                                        playing = false
                                        true
                                    }
                                    prepareAsync()
                                }
                            } catch (e: Exception) {
                                releasePlayer()
                                errorText = e.message ?: videoResources.getString(R.string.browser_video_failed)
                            }
                        }

                        override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
                            applyTextureMatrix(tv, videoWidth, videoHeight, fillNow)
                        }

                        override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                            releasePlayer()
                            return true
                        }

                        override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
                    }
                }
            },
            update = { tv ->
                tv.keepScreenOn = playing
                applyTextureMatrix(tv, videoWidth, videoHeight, fillScreen)
            },
        )

        if (!prepared && errorText == null) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
        }

        AnimatedVisibility(
            visible = controlsVisible && prepared,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(Modifier.fillMaxSize()) {
                // Hidden over single frames, where they would cover the picture.
                if (!frames.active) Row(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilledTonalIconButton(
                        onClick = { seekRelative(-10_000L) },
                        modifier = Modifier.size(52.dp),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = MediaScrimStrong,
                            contentColor = Color.White,
                        ),
                    ) {
                        Icon(Icons.Outlined.Replay10, contentDescription = stringResource(R.string.browser_media_rewind))
                    }
                    FilledIconButton(
                        onClick = ::togglePlayPause,
                        modifier = Modifier.size(68.dp),
                    ) {
                        Icon(
                            imageVector = if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = stringResource(if (playing) R.string.browser_media_pause else R.string.browser_media_play),
                            modifier = Modifier.size(36.dp),
                        )
                    }
                    FilledTonalIconButton(
                        onClick = { seekRelative(10_000L) },
                        modifier = Modifier.size(52.dp),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = MediaScrimStrong,
                            contentColor = Color.White,
                        ),
                    ) {
                        Icon(Icons.Outlined.Forward10, contentDescription = stringResource(R.string.browser_media_forward))
                    }
                }

                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, MediaScrimMid, MediaScrimStrong)))
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    val displayedPos = if (frames.active) frames.timeMs else if (scrubbing) scrubMs else positionMs
                    val maxDur = max(durationMs, 1L)
                    if (frames.active) FrameStrip(frames, videoRotation, ::stepFrames, ::leaveFrames)
                    Slider(
                        value = (displayedPos.toFloat() / maxDur.toFloat()).coerceIn(0f, 1f),
                        onValueChange = { frac ->
                            leaveFrames()
                            scrubbing = true
                            scrubMs = (frac * maxDur).toLong()
                            touchTick++
                            // The picture follows the drag a few times a second.
                            val now = android.os.SystemClock.uptimeMillis()
                            if (now - lastScrubSeek > 200) {
                                lastScrubSeek = now
                                player?.let { mp -> if (prepared) seekPlayer(mp, scrubMs) }
                            }
                        },
                        onValueChangeFinished = {
                            // Not after a hold, which ended this drag at its own frame.
                            if (scrubbing) {
                                player?.let { mp -> if (prepared) seekPlayer(mp, scrubMs) }
                                positionMs = scrubMs
                            }
                            scrubbing = false
                            touchTick++
                        },
                        colors = SliderDefaults.colors(
                            thumbColor = MaterialTheme.colorScheme.primary,
                            activeTrackColor = MaterialTheme.colorScheme.primary,
                            inactiveTrackColor = Color.White.copy(alpha = 0.28f),
                        ),
                        // Its ends reach the edges, where a swipe would go back.
                        modifier = Modifier
                            .systemGestureExclusion()
                            .holdForFrames(frames, LocalLayoutDirection.current == LayoutDirection.Rtl, ::touchBar, ::holdFrames, ::stepFrames),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "${if (frames.active) formatFrameTime(displayedPos) else formatMediaDuration(displayedPos)} / ${formatMediaDuration(durationMs)}",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White,
                            maxLines = 1,
                            softWrap = false,
                        )
                        // The buttons share what the clock leaves, narrower on small screens.
                        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                            val share = Modifier.weight(1f, fill = false)
                            IconButton(modifier = share, onClick = {
                                videoRotation = (videoRotation + 270) % 360
                                touchTick++
                            }) {
                                Icon(Icons.Outlined.RotateLeft, contentDescription = stringResource(R.string.browser_media_rotate_left), tint = Color.White)
                            }
                            IconButton(modifier = share, onClick = {
                                videoRotation = (videoRotation + 90) % 360
                                touchTick++
                            }) {
                                Icon(Icons.Outlined.RotateRight, contentDescription = stringResource(R.string.browser_media_rotate_right), tint = Color.White)
                            }
                            if (canSaveVideoRotation && videoRotation != savedVideoRotation) {
                                IconButton(modifier = share, enabled = !savingVideoRotation, onClick = {
                                    touchTick++
                                    savingVideoRotation = true
                                    val turn = videoRotation
                                    val delta = (turn - savedVideoRotation + 360) % 360
                                    videoSaveScope.launch {
                                        val saved = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { saveVideoRotation(entry.path, delta) }
                                        savingVideoRotation = false
                                        if (saved) {
                                            savedVideoRotation = turn
                                        } else {
                                            android.widget.Toast.makeText(videoContext, R.string.browser_media_save_rotation_failed, android.widget.Toast.LENGTH_LONG).show()
                                        }
                                    }
                                }) {
                                    Icon(Icons.Outlined.Save, contentDescription = stringResource(R.string.browser_media_save_rotation), tint = MaterialTheme.colorScheme.primary)
                                }
                            }
                            IconButton(modifier = share, onClick = {
                                onToggleFill()
                                touchTick++
                            }) {
                                Icon(
                                    Icons.Outlined.AspectRatio,
                                    contentDescription = stringResource(if (fillScreen) R.string.browser_media_fit else R.string.browser_media_fill),
                                    tint = if (fillScreen) MaterialTheme.colorScheme.primary else Color.White,
                                )
                            }
                            IconButton(modifier = share, onClick = {
                                muted = !muted
                                touchTick++
                            }) {
                                Icon(
                                    if (muted) Icons.AutoMirrored.Outlined.VolumeOff else Icons.AutoMirrored.Outlined.VolumeUp,
                                    contentDescription = stringResource(R.string.browser_media_mute),
                                    tint = Color.White,
                                )
                            }
                            IconButton(modifier = share, onClick = {
                                looping = !looping
                                touchTick++
                            }) {
                                Icon(
                                    if (looping) Icons.Outlined.RepeatOne else Icons.Outlined.Repeat,
                                    contentDescription = stringResource(R.string.browser_media_loop),
                                    tint = if (looping) MaterialTheme.colorScheme.primary else Color.White,
                                )
                            }
                            TextButton(modifier = share, contentPadding = PaddingValues(0.dp), onClick = {
                                speedIndex = (speedIndex + 1) % MediaPlaybackSpeeds.size
                                touchTick++
                            }) {
                                val speed = MediaPlaybackSpeeds[speedIndex]
                                val label = if (speed % 1f == 0f) "${speed.toInt()}×" else "${speed}×"
                                Text(label, color = Color.White, maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }
            }
        }
    }
}

// Built-in audio card with art, scrubbing, loop, mute and speed.
@Composable
private fun AudioPlayerPage(
    entry: MediaEntry,
    active: Boolean,
    details: MediaDetails?,
    onOpenWith: () -> Unit,
) {
    val appContext = LocalContext.current
    val appResources = LocalResources.current
    val audioLifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    var player by remember(entry.path, active) { mutableStateOf<MediaPlayer?>(null) }
    var prepared by remember(entry.path, active) { mutableStateOf(false) }
    var playing by remember(entry.path, active) { mutableStateOf(false) }
    var durationMs by remember(entry.path, active) { mutableLongStateOf(0L) }
    var positionMs by remember(entry.path, active) { mutableLongStateOf(0L) }
    var scrubbing by remember(entry.path, active) { mutableStateOf(false) }
    var scrubMs by remember(entry.path, active) { mutableLongStateOf(0L) }
    var muted by remember(entry.path) { mutableStateOf(false) }
    var looping by remember(entry.path) { mutableStateOf(false) }
    var speedIndex by remember(entry.path) { mutableIntStateOf(1) }
    var errorText by remember(entry.path, active) { mutableStateOf<String?>(null) }

    fun releasePlayer() {
        player?.let { mp ->
            runCatching { if (mp.isPlaying) mp.stop() }
            runCatching { mp.release() }
        }
        player = null
        prepared = false
        playing = false
    }

    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        player?.let { mp ->
            if (prepared && mp.isPlaying) {
                runCatching { mp.pause() }
                playing = false
            }
        }
    }

    DisposableEffect(entry.path, active) {
        if (active) {
            try {
                val mp = MediaPlayer().apply {
                    setMediaSource(appContext, entry.path)
                    setOnPreparedListener { ready ->
                        prepared = true
                        durationMs = ready.duration.toLong().coerceAtLeast(0L)
                        ready.isLooping = looping
                        if (audioLifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) {
                            ready.start()
                            playing = true
                        }
                    }
                    setOnCompletionListener {
                        if (!looping) {
                            playing = false
                            positionMs = durationMs
                        }
                    }
                    setOnErrorListener { _, what, extra ->
                        errorText = appResources.getString(R.string.browser_media_unsupported_audio, "$what/$extra")
                        playing = false
                        true
                    }
                    prepareAsync()
                }
                player = mp
            } catch (e: Exception) {
                errorText = e.message ?: appResources.getString(R.string.browser_audio_failed)
            }
        }
        onDispose { releasePlayer() }
    }

    LaunchedEffect(player, prepared, muted, looping, speedIndex) {
        val mp = player ?: return@LaunchedEffect
        if (!prepared) return@LaunchedEffect
        val vol = if (muted) 0f else 1f
        runCatching { mp.setVolume(vol, vol) }
        runCatching { mp.isLooping = looping }
        applyPlaybackSpeed(mp, MediaPlaybackSpeeds[speedIndex])
    }

    LaunchedEffect(player, prepared, playing, scrubbing) {
        while (prepared && playing) {
            if (!scrubbing) {
                player?.let { mp ->
                    positionMs = runCatching { mp.currentPosition.toLong() }.getOrDefault(positionMs)
                }
            }
            delay(250L)
        }
    }

    if (errorText != null) {
        MediaErrorCard(entry.name, detail = errorText, onOpenWith = onOpenWith)
        return
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MediaCanvas)
            .padding(horizontal = 24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(28.dp),
            modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                val art = details?.albumArt
                if (art != null) {
                    Image(
                        bitmap = art,
                        contentDescription = entry.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(180.dp).clip(RoundedCornerShape(20.dp)),
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(120.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Outlined.MusicNote,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(56.dp),
                        )
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = details?.trackTitle ?: entry.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                    val meta = listOfNotNull(details?.artist, details?.album).joinToString(" · ")
                    if (meta.isNotEmpty()) {
                        Text(
                            text = meta,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                val displayedPos = if (scrubbing) scrubMs else positionMs
                val maxDur = max(durationMs, 1L)
                Column(Modifier.fillMaxWidth()) {
                    Slider(
                        value = (displayedPos.toFloat() / maxDur.toFloat()).coerceIn(0f, 1f),
                        enabled = prepared,
                        onValueChange = { frac ->
                            scrubbing = true
                            scrubMs = (frac * maxDur).toLong()
                        },
                        onValueChangeFinished = {
                            player?.let { mp -> if (prepared) seekPlayer(mp, scrubMs) }
                            positionMs = scrubMs
                            scrubbing = false
                        },
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(formatMediaDuration(displayedPos), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(formatMediaDuration(durationMs), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = { muted = !muted }) {
                        Icon(
                            if (muted) Icons.AutoMirrored.Outlined.VolumeOff else Icons.AutoMirrored.Outlined.VolumeUp,
                            contentDescription = stringResource(R.string.browser_media_mute),
                        )
                    }
                    FilledTonalIconButton(
                        enabled = prepared,
                        onClick = {
                            player?.let { mp ->
                                val next = (mp.currentPosition.toLong() - 10_000L).coerceAtLeast(0L)
                                seekPlayer(mp, next)
                                positionMs = next
                            }
                        },
                    ) {
                        Icon(Icons.Outlined.Replay10, contentDescription = stringResource(R.string.browser_media_rewind))
                    }
                    FilledIconButton(
                        enabled = prepared,
                        onClick = {
                            player?.let { mp ->
                                if (mp.isPlaying) {
                                    mp.pause()
                                    playing = false
                                } else {
                                    mp.start()
                                    playing = true
                                }
                            }
                        },
                        modifier = Modifier.size(60.dp),
                    ) {
                        Icon(
                            if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = stringResource(if (playing) R.string.browser_media_pause else R.string.browser_media_play),
                            modifier = Modifier.size(32.dp),
                        )
                    }
                    FilledTonalIconButton(
                        enabled = prepared,
                        onClick = {
                            player?.let { mp ->
                                val next = (mp.currentPosition.toLong() + 10_000L).coerceAtMost(durationMs)
                                seekPlayer(mp, next)
                                positionMs = next
                            }
                        },
                    ) {
                        Icon(Icons.Outlined.Forward10, contentDescription = stringResource(R.string.browser_media_forward))
                    }
                    IconButton(onClick = { looping = !looping }) {
                        Icon(
                            if (looping) Icons.Outlined.RepeatOne else Icons.Outlined.Repeat,
                            contentDescription = stringResource(R.string.browser_media_loop),
                            tint = if (looping) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                TextButton(onClick = { speedIndex = (speedIndex + 1) % MediaPlaybackSpeeds.size }) {
                    val speed = MediaPlaybackSpeeds[speedIndex]
                    val label = if (speed % 1f == 0f) "${speed.toInt()}×" else "${speed}×"
                    Text(stringResource(R.string.browser_media_speed, label))
                }
            }
        }
    }
}

// Jumps to the nearest keyframe, which shows at once.
private fun seekPlayer(mp: MediaPlayer, targetMs: Long) {
    mp.seekTo(targetMs.coerceIn(0L, Int.MAX_VALUE.toLong()), MediaPlayer.SEEK_CLOSEST_SYNC)
}

// PlaybackParams resumes a paused player, so pause again.
private fun applyPlaybackSpeed(mp: MediaPlayer, speed: Float) {
    runCatching {
        val wasPlaying = mp.isPlaying
        mp.playbackParams = PlaybackParams().setSpeed(speed)
        if (!wasPlaying && mp.isPlaying) mp.pause()
    }
}

@Composable
private fun MediaErrorCard(
    name: String,
    detail: String? = null,
    onOpenWith: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MediaCanvas)
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier.widthIn(max = 380.dp).fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    Icons.Outlined.BrokenImage,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(48.dp),
                )
                Text(
                    text = stringResource(R.string.browser_media_load_failed),
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = detail ?: name,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Button(onClick = onOpenWith) {
                    Text(stringResource(R.string.browser_open_with))
                }
            }
        }
    }
}

@Composable
private fun MediaDetailsSheet(
    entry: MediaEntry,
    details: MediaDetails?,
    sizeText: String,
    dateText: String,
    onOpenWith: () -> Unit,
    onClose: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(stringResource(R.string.browser_media_info), style = MaterialTheme.typography.titleLarge)
        HorizontalDivider()
        DetailLine(stringResource(R.string.browser_props_name), entry.name)
        // A file opened from another app copies its real path when it is known.
        val copyPath = entry.shownPath ?: entry.path.takeUnless { isContentSource(it) }
        if (copyPath == null) {
            DetailLine(stringResource(R.string.browser_props_location), entry.path)
        } else {
            val detailsContext = LocalContext.current
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { DetailLine(stringResource(R.string.browser_props_location), parentOf(copyPath) ?: "/") }
                IconButton(onClick = { copyLocation(detailsContext, entry.name, copyPath) }) {
                    Icon(Icons.Outlined.ContentCopy, contentDescription = stringResource(R.string.browser_props_copy_path))
                }
            }
        }
        DetailLine(stringResource(R.string.browser_props_type), mimeTypeOf(entry.name))
        DetailLine(stringResource(R.string.browser_props_size), sizeText)
        DetailLine(stringResource(R.string.browser_props_modified), dateText)
        val w = details?.width
        val h = details?.height
        if (w != null && h != null && w > 0 && h > 0) {
            val mp = (w.toDouble() * h.toDouble()) / 1_000_000.0
            val resText = if (entry.kind == FileKind.IMAGE && mp >= 0.1) {
                String.format(Locale.US, "%d × %d (%.1f MP)", w, h, mp)
            } else {
                "$w × $h"
            }
            DetailLine(stringResource(R.string.browser_media_dimensions), resText)
        }
        details?.durationMs?.takeIf { it > 0L }?.let {
            DetailLine(stringResource(R.string.browser_media_duration), formatMediaDuration(it))
        }
        details?.bitrateKbps?.takeIf { it > 0 }?.let {
            DetailLine(stringResource(R.string.browser_media_bitrate), "$it kbps")
        }
        details?.artist?.let { DetailLine(stringResource(R.string.browser_media_artist), it) }
        details?.album?.let { DetailLine(stringResource(R.string.browser_media_album), it) }
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
        ) {
            if (copyPath != null) {
                val copyContext = LocalContext.current
                FilledTonalButton(onClick = { copyLocation(copyContext, entry.name, copyPath) }) {
                    Text(stringResource(R.string.browser_copy_location))
                }
            }
            FilledTonalButton(onClick = onOpenWith) {
                Text(stringResource(R.string.browser_open_with))
            }
            TextButton(onClick = onClose) {
                Text(stringResource(R.string.browser_close))
            }
        }
    }
}

@Composable
private fun DetailLine(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

private const val SLIDESHOW_MS = 3_000L

private fun isJpeg(name: String): Boolean = name.lowercase(java.util.Locale.ROOT).let { it.endsWith(".jpg") || it.endsWith(".jpeg") }

// Turns a JPEG via its EXIF tag, losslessly; degrees clockwise.
internal fun saveJpegRotation(path: String, degrees: Int): Boolean = runCatching {
    val turns = ((degrees / 90) % 4 + 4) % 4
    if (turns == 0) return@runCatching true
    // Changed on a copy then swapped, so the original stays whole.
    val original = java.io.File(path)
    val copy = java.io.File(original.parentFile, ".${original.name}.hatch-rotate")
    try {
        original.copyTo(copy, overwrite = true)
        val exif = android.media.ExifInterface(copy.path)
        val current = exif.getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, android.media.ExifInterface.ORIENTATION_NORMAL)
        exif.setAttribute(android.media.ExifInterface.TAG_ORIENTATION, rotatedOrientation(current, turns).toString())
        exif.saveAttributes()
        java.io.FileOutputStream(copy, true).use { it.fd.sync() }
        copy.setLastModified(System.currentTimeMillis())
        copy.renameTo(original)
    } finally {
        if (copy.exists()) copy.delete()
    }
}.getOrDefault(false)

// EXIF orientation after turns clockwise; mirrors stay mirrored.
internal fun rotatedOrientation(orientation: Int, turns: Int): Int {
    val plain = listOf(1, 6, 3, 8)
    val mirrored = listOf(2, 7, 4, 5)
    val list = if (orientation in mirrored) mirrored else plain
    val start = list.indexOf(orientation).coerceAtLeast(0)
    return list[(start + turns) % 4]
}

// Android's "Use as" screen: wallpaper, contact photo and more.
private fun setImageAs(context: android.content.Context, entry: MediaEntry) {
    val uri = if (isContentSource(entry.path)) {
        android.net.Uri.parse(entry.path)
    } else {
        runCatching { io.github.xnick417x.hatch.files.FilesGraph.get(context).opener.uriFor(entry.path) }.getOrNull() ?: return
    }
    val mime = io.github.xnick417x.hatch.files.mimeTypeOf(entry.name)
    val intent = android.content.Intent(android.content.Intent.ACTION_ATTACH_DATA)
        .setDataAndType(uri, mime)
        .putExtra("mimeType", mime)
        .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
    runCatching {
        context.startActivity(
            android.content.Intent.createChooser(intent, null)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION),
        )
    }
}

// The phone's own photo or video editor, through Android's chooser.
private fun editMedia(context: android.content.Context, entry: MediaEntry) {
    val mime = io.github.xnick417x.hatch.files.mimeTypeOf(entry.name)
    if (isContentSource(entry.path)) {
        startEditor(context, listOf(android.net.Uri.parse(entry.path)), mime)
        return
    }
    val own = runCatching { io.github.xnick417x.hatch.files.FilesGraph.get(context).opener.uriFor(entry.path) }.getOrNull()
    val indexed = galleryUri(context, entry)
    if (indexed != null) {
        startEditor(context, listOfNotNull(indexed, own), mime)
        return
    }
    // Not in the gallery yet: a scan adds it and hands back its link.
    val main = android.os.Handler(android.os.Looper.getMainLooper())
    android.media.MediaScannerConnection.scanFile(context.applicationContext, arrayOf(entry.path), arrayOf(mime)) { _, scanned ->
        main.post { startEditor(context, listOfNotNull(scanned, own), mime) }
    }
}

private fun startEditor(context: android.content.Context, links: List<android.net.Uri>, mime: String) {
    val read = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
    val grants = listOf(read or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION, read)
    val galleries = videoGalleries(context, mime)
    // A link or grant Android won't let Hatch pass on falls back to the next.
    for (uri in links) {
        for (grant in grants) {
            val intent = android.content.Intent(android.content.Intent.ACTION_EDIT)
                .setDataAndType(uri, mime)
                .addFlags(grant)
            val viaGallery = galleries.map {
                android.content.Intent(REVIEW_ACTION).setComponent(it).setDataAndType(uri, mime).addFlags(grant)
            }
            val started = runCatching {
                context.startActivity(
                    android.content.Intent.createChooser(intent, null)
                        .putExtra(android.content.Intent.EXTRA_INITIAL_INTENTS, viaGallery.toTypedArray())
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or grant),
                )
            }.isSuccess
            if (started) return
        }
    }
}

private const val REVIEW_ACTION = "com.android.camera.action.REVIEW"
private val SAMPLE_MEDIA = android.net.Uri.parse("content://media/external/file/1")

private fun activitiesFor(context: android.content.Context, action: String, mime: String): List<android.content.ComponentName> = runCatching {
    context.packageManager.queryIntentActivities(android.content.Intent(action).setDataAndType(SAMPLE_MEDIA, mime), 0)
        .map { android.content.ComponentName(it.activityInfo.packageName, it.activityInfo.name) }
}.getOrDefault(emptyList())

// Galleries that keep their video editor to themselves; it opens from their own Edit button.
private fun videoGalleries(context: android.content.Context, mime: String): List<android.content.ComponentName> {
    if (!mime.startsWith("video/")) return emptyList()
    val editors = activitiesFor(context, android.content.Intent.ACTION_EDIT, mime).map { it.packageName }
    val photoApps = activitiesFor(context, REVIEW_ACTION, "image/jpeg").map { it.packageName }
    return activitiesFor(context, REVIEW_ACTION, mime).filter { it.packageName in photoApps && it.packageName !in editors }
}

// Editors such as Google Photos work best with the gallery's own link.
private fun galleryUri(context: android.content.Context, entry: MediaEntry): android.net.Uri? = runCatching {
    val base = if (entry.kind == FileKind.VIDEO) {
        android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    } else {
        android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    }
    val column = android.provider.MediaStore.MediaColumns.DATA
    context.contentResolver.query(base, arrayOf(android.provider.BaseColumns._ID), "$column = ?", arrayOf(entry.path), null)?.use { c ->
        if (c.moveToFirst()) android.content.ContentUris.withAppendedId(base, c.getLong(0)) else null
    }
}.getOrNull()

// Photos and videos on the phone or from another app, when an editor exists.
internal fun canEditMedia(context: android.content.Context, entry: MediaEntry): Boolean {
    if (entry.kind != FileKind.IMAGE && entry.kind != FileKind.VIDEO) return false
    // Server files and archive previews live in Hatch's own storage.
    if (!isContentSource(entry.path) && isAppPrivate(context, entry.path)) return false
    val mime = io.github.xnick417x.hatch.files.mimeTypeOf(entry.name)
    return activitiesFor(context, android.content.Intent.ACTION_EDIT, mime).isNotEmpty() || videoGalleries(context, mime).isNotEmpty()
}

private fun isAppPrivate(context: android.content.Context, path: String): Boolean {
    val file = runCatching { File(path).canonicalPath }.getOrDefault(path)
    val roots = listOfNotNull(context.dataDir, context.cacheDir, context.externalCacheDir, context.getExternalFilesDir(null)?.parentFile)
    return roots.any { root ->
        val r = runCatching { root.canonicalPath }.getOrDefault(root.path)
        file == r || file.startsWith("$r/")
    }
}

// Files handed over by other apps arrive as content:// links instead of paths.
internal fun isContentSource(path: String): Boolean = path.startsWith("content://")

// What the image loader reads: a link from another app, or a file on the phone.
internal fun mediaModel(path: String): Any = if (isContentSource(path)) android.net.Uri.parse(path) else File(path)

// The viewer's loader plays GIF and animated WebP.
internal object AnimatedImages {
    @Volatile private var loader: coil3.ImageLoader? = null

    fun loader(context: android.content.Context): coil3.ImageLoader = loader ?: synchronized(this) {
        loader ?: coil3.SingletonImageLoader.get(context).newBuilder()
            .components { add(coil3.gif.AnimatedImageDecoder.Factory()) }
            .build()
            .also { loader = it }
    }
}

private fun MediaPlayer.setMediaSource(context: android.content.Context, path: String) {
    if (isContentSource(path)) setDataSource(context, android.net.Uri.parse(path)) else setDataSource(path)
}

// Copies the full path and says so.
private fun copyLocation(context: android.content.Context, name: String, path: String) {
    context.getSystemService(android.content.ClipboardManager::class.java)
        ?.setPrimaryClip(android.content.ClipData.newPlainText(name, path))
    android.widget.Toast.makeText(context, context.getString(R.string.browser_location_copied), android.widget.Toast.LENGTH_SHORT).show()
}

private fun isRotatableVideo(name: String): Boolean =
    name.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT) in setOf("mp4", "m4v", "mov", "3gp")

// Turns a video via its rotation tag; streams copied, degrees clockwise.
internal fun saveVideoRotation(path: String, degrees: Int): Boolean = runCatching {
    val turn = ((degrees % 360) + 360) % 360
    if (turn == 0) return@runCatching true
    val original = File(path)
    val copy = File(original.parentFile, ".${original.name}.hatch-rotate")
    val retriever = android.media.MediaMetadataRetriever()
    val existing = try {
        retriever.setDataSource(path)
        retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
    } finally {
        runCatching { retriever.release() }
    }
    val extractor = android.media.MediaExtractor()
    var muxer: android.media.MediaMuxer? = null
    try {
        extractor.setDataSource(path)
        val mux = android.media.MediaMuxer(copy.path, android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        muxer = mux
        mux.setOrientationHint((existing + turn) % 360)
        val tracks = IntArray(extractor.trackCount) { -1 }
        var bufferSize = 1 shl 20
        for (i in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(i)
            val mime = format.getString(android.media.MediaFormat.KEY_MIME).orEmpty()
            if (!mime.startsWith("video/") && !mime.startsWith("audio/")) continue
            tracks[i] = mux.addTrack(format)
            extractor.selectTrack(i)
            if (format.containsKey(android.media.MediaFormat.KEY_MAX_INPUT_SIZE)) {
                bufferSize = maxOf(bufferSize, format.getInteger(android.media.MediaFormat.KEY_MAX_INPUT_SIZE))
            }
        }
        if (tracks.none { it >= 0 }) error("no tracks")
        mux.start()
        val buffer = java.nio.ByteBuffer.allocate(maxOf(bufferSize, 4 shl 20))
        val info = android.media.MediaCodec.BufferInfo()
        while (true) {
            val size = extractor.readSampleData(buffer, 0)
            if (size < 0) break
            val track = tracks[extractor.sampleTrackIndex]
            if (track >= 0) {
                val key = extractor.sampleFlags and android.media.MediaExtractor.SAMPLE_FLAG_SYNC != 0
                info.set(0, size, extractor.sampleTime, if (key) android.media.MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                mux.writeSampleData(track, buffer, info)
            }
            extractor.advance()
        }
        mux.stop()
        mux.release()
        muxer = null
        java.io.FileOutputStream(copy, true).use { it.fd.sync() }
        copy.setLastModified(original.lastModified())
        copy.renameTo(original)
    } finally {
        runCatching { muxer?.release() }
        extractor.release()
        if (copy.exists()) copy.delete()
    }
}.getOrDefault(false)
