package io.github.xnick417x.hatch.feature.browser

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// How long the scrubber is held still before single frames show.
private const val HOLD_MS = 2_000L
private const val WINDOW_US = 2_000_000L
private const val EDGE_FRAMES = 15
private const val MAX_THUMBS = 60
private const val THUMB_PIXELS = 240
// Steps for a video whose frame times can't be read.
private const val FALLBACK_STEP_US = 33_333L
private val FrameWidth = 44.dp
private val FrameHeight = 56.dp

// Shows a paused video one frame at a time.
@Stable
internal class FrameScrub(private val context: Context, private val path: String, private val scope: CoroutineScope) {
    var active by mutableStateOf(false)
        private set
    var timeUs by mutableLongStateOf(0L)
        private set
    var times by mutableStateOf(LongArray(0))
        private set
    val thumbs = mutableStateMapOf<Long, ImageBitmap>()
    val timeMs: Long get() = seekMillis(timeUs)

    private var player: MediaPlayer? = null
    private var loading: Job? = null
    private var queued = 0
    private var seeking = false
    private var wanted: Long? = null
    private var drawing: Job? = null
    private var wantedThumbs = emptyList<Long>()
    private val failed = mutableSetOf<Long>()
    private val pictures = FramePictures(context, path)

    fun enter(mp: MediaPlayer, atMs: Long) {
        leave()
        player = mp
        timeUs = atMs * 1000L
        active = true
        mp.setOnSeekCompleteListener {
            seeking = false
            wanted?.let { next ->
                wanted = null
                seek(next)
            }
        }
        load()
    }

    // True when another frame shows.
    fun step(frames: Int): Boolean {
        if (!active || frames == 0) return false
        if (times.isEmpty()) {
            queued += frames
            return false
        }
        val index = (nearestFrame(times, timeUs) + frames).coerceIn(times.indices)
        if ((index < EDGE_FRAMES || index >= times.size - EDGE_FRAMES) && loading?.isActive != true) load(times[index])
        if (times[index] == timeUs) return false
        timeUs = times[index]
        seek(timeUs)
        return true
    }

    fun leave() {
        active = false
        loading?.cancel()
        loading = null
        queued = 0
        seeking = false
        wanted = null
        wantedThumbs = emptyList()
        times = LongArray(0)
        runCatching { player?.setOnSeekCompleteListener(null) }
        player = null
    }

    fun close() {
        leave()
        drawing?.cancel()
        thumbs.clear()
        // A picture may still be decoding, and closing waits for it.
        Thread(pictures::close).start()
    }

    // One picture at a time, always the first still missing of the newest list.
    fun showThumbs(around: List<Long>) {
        wantedThumbs = around
        if (drawing?.isActive == true) return
        drawing = scope.launch {
            while (true) {
                val next = wantedThumbs.firstOrNull { it !in thumbs && it !in failed } ?: break
                val picture = withContext(Dispatchers.IO) { pictures.at(next) }
                if (picture == null) failed += next else keep(next, picture)
            }
        }
    }

    private fun keep(at: Long, picture: ImageBitmap) {
        if (thumbs.size >= MAX_THUMBS) {
            thumbs.keys.sortedByDescending { abs(it - timeUs) }.take(MAX_THUMBS / 3).forEach(thumbs::remove)
        }
        thumbs[at] = picture
    }

    private fun load(aroundUs: Long = timeUs) {
        loading = scope.launch {
            val found = withContext(Dispatchers.IO) { frameTimes(context, path, aroundUs) }
            val first = times.isEmpty()
            times = found
            if (first) {
                timeUs = found[nearestFrame(found, timeUs)]
                seek(timeUs)
                val steps = queued
                queued = 0
                loading = null
                step(steps)
            }
        }
    }

    // One seek at a time; while it runs only the newest frame waits.
    private fun seek(us: Long) {
        if (seeking) {
            wanted = us
            return
        }
        seeking = true
        runCatching { player?.seekTo(seekMillis(us), MediaPlayer.SEEK_CLOSEST) }.onFailure { seeking = false }
    }
}

// Small pictures of single frames.
private class FramePictures(private val context: Context, private val path: String) {
    private var retriever: MediaMetadataRetriever? = null
    private var closed = false

    @Synchronized
    fun at(timeUs: Long): ImageBitmap? {
        if (closed) return null
        return runCatching {
            val source = retriever ?: MediaMetadataRetriever().also {
                retriever = it
                if (isContentSource(path)) it.setDataSource(context, Uri.parse(path)) else it.setDataSource(path)
            }
            source.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST, THUMB_PIXELS, THUMB_PIXELS)?.asImageBitmap()
        }.getOrNull()
    }

    @Synchronized
    fun close() {
        closed = true
        runCatching { retriever?.release() }
        retriever = null
    }
}

// The times of the frames around a point, in the order they show.
private fun frameTimes(context: Context, path: String, aroundUs: Long): LongArray {
    val found = ArrayList<Long>()
    val extractor = MediaExtractor()
    try {
        if (isContentSource(path)) extractor.setDataSource(context, Uri.parse(path), null) else extractor.setDataSource(path)
        val track = (0 until extractor.trackCount).first {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/")
        }
        extractor.selectTrack(track)
        extractor.seekTo((aroundUs - WINDOW_US).coerceAtLeast(0L), MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        // Frames are stored out of order, so it reads a little past the end.
        while (extractor.sampleTime in 0..aroundUs + WINDOW_US * 3 / 2) {
            found += extractor.sampleTime
            if (!extractor.advance()) break
        }
    } catch (_: Exception) {
        found.clear()
    } finally {
        extractor.release()
    }
    val times = found.filter { it <= aroundUs + WINDOW_US }.distinct().sorted().toLongArray()
    return if (times.isEmpty()) evenFrames(aroundUs) else times
}

internal fun evenFrames(aroundUs: Long): LongArray {
    val center = aroundUs / FALLBACK_STEP_US
    return LongArray(121) { (center - 60 + it) * FALLBACK_STEP_US }.filter { it >= 0L }.toLongArray()
}

// Rounded down: the player shows the first frame at or after the time it is given.
internal fun seekMillis(timeUs: Long): Long = timeUs / 1000L

// The index of the frame closest to a time; the times are sorted.
internal fun nearestFrame(times: LongArray, timeUs: Long): Int {
    val at = times.binarySearch(timeUs)
    if (at >= 0) return at
    val after = -at - 1
    return when {
        after == 0 -> 0
        after == times.size -> times.size - 1
        timeUs - times[after - 1] <= times[after] - timeUs -> after - 1
        else -> after
    }
}

// The time with its thousandths, as frames are closer than a second.
internal fun formatFrameTime(millis: Long): String =
    formatMediaDuration(millis) + String.format(Locale.US, ".%03d", millis.coerceAtLeast(0L) % 1000L)

// Watches a finger on the scrubber: held still it calls onHold, then moves by frames.
internal fun Modifier.holdForFrames(key: Any?, rtl: Boolean, onTouch: (Boolean) -> Unit, onHold: () -> Boolean, onStep: (Int) -> Unit): Modifier =
    pointerInput(key, rtl) {
        val slack = 6.dp.toPx()
        val perFrame = 10.dp.toPx()
        awaitEachGesture {
            onTouch(false)
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            onTouch(true)
            var x = down.position.x
            // True once lifted, false after a move, null when the time ran out.
            while (true) {
                val from = x
                val lifted = withTimeoutOrNull(HOLD_MS) {
                    while (true) {
                        val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id }
                        if (change == null || !change.pressed) return@withTimeoutOrNull true
                        x = change.position.x
                        if (abs(x - from) > slack) return@withTimeoutOrNull false
                    }
                    @Suppress("UNREACHABLE_CODE")
                    true
                }
                if (lifted == true) return@awaitEachGesture
                if (lifted == null) break
            }
            if (!onHold()) return@awaitEachGesture
            var moved = 0f
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == down.id }
                // Kept from the slider, which would jump to the finger.
                event.changes.forEach { it.consume() }
                if (change == null || !change.pressed) break
                moved += (change.position.x - x) * if (rtl) -1 else 1
                x = change.position.x
                val frames = (moved / perFrame).toInt()
                if (frames != 0) {
                    moved -= frames * perFrame
                    onStep(frames)
                }
            }
        }
    }

// The frames around the shown one; dragging it or the arrows move by single frames.
@Composable
internal fun FrameStrip(frames: FrameScrub, turn: Int, onStep: (Int) -> Unit, onClose: () -> Unit) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Row(Modifier.fillMaxWidth().systemGestureExclusion(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { onStep(-1) }) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = stringResource(R.string.browser_media_frame_previous), tint = Color.White)
        }
        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .height(FrameHeight)
                .pointerInput(frames, rtl) {
                    var moved = 0f
                    detectHorizontalDragGestures(onDragStart = { moved = 0f }) { change, by ->
                        change.consume()
                        moved += if (rtl) by else -by
                        val steps = (moved / FrameWidth.toPx()).toInt()
                        if (steps != 0) {
                            moved -= steps * FrameWidth.toPx()
                            onStep(steps)
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            val side = (((maxWidth / FrameWidth).toInt() - 1) / 2).coerceAtLeast(0)
            val times = frames.times
            val center = if (times.isEmpty()) 0 else nearestFrame(times, frames.timeUs)
            val shown = (-side..side).map { times.getOrNull(center + it) }
            LaunchedEffect(shown) {
                frames.showThumbs(shown.filterNotNull().sortedBy { abs(it - frames.timeUs) })
            }
            // Lying down before a quarter turn, so it fills the square once turned.
            val size = if (turn % 180 != 0) Modifier.requiredSize(FrameHeight, FrameWidth) else Modifier.fillMaxSize()
            Row(horizontalArrangement = Arrangement.Center) {
                shown.forEachIndexed { index, time ->
                    val current = index == side
                    val shape = RoundedCornerShape(4.dp)
                    Box(
                        Modifier
                            .width(FrameWidth)
                            .height(FrameHeight)
                            .clip(shape)
                            .background(if (time == null) Color.Transparent else Color.White.copy(alpha = 0.12f))
                            .border(if (current) 2.dp else 0.5.dp, if (current) MaterialTheme.colorScheme.primary else Color.Transparent, shape),
                        contentAlignment = Alignment.Center,
                    ) {
                        time?.let { frames.thumbs[it] }?.let {
                            Image(it, contentDescription = null, modifier = size.rotate(turn.toFloat()), contentScale = ContentScale.Crop)
                        }
                    }
                }
            }
        }
        IconButton(onClick = { onStep(1) }) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = stringResource(R.string.browser_media_frame_next), tint = Color.White)
        }
        IconButton(onClick = onClose) {
            Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.browser_close), tint = Color.White)
        }
    }
}
