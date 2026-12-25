package io.github.xnick417x.hatch.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull

// Slim, translucent draggable fast-scroll bar for LazyColumn lists.
@Composable
fun LazyListFastScrollbar(
    state: LazyListState,
    modifier: Modifier = Modifier,
) {
    val metrics by remember(state) {
        derivedStateOf {
            val info = state.layoutInfo
            val visible = info.visibleItemsInfo
            val total = info.totalItemsCount
            val avgSize = if (visible.isNotEmpty()) {
                visible.sumOf { it.size }.toFloat() / visible.size.toFloat()
            } else {
                1f
            }.coerceAtLeast(1f)
            val viewport = (info.viewportEndOffset - info.viewportStartOffset).coerceAtLeast(1)
            val totalHeight = total * avgSize
            val maxScroll = max(totalHeight - viewport, 1f)
            val currentScroll = state.firstVisibleItemIndex * avgSize + state.firstVisibleItemScrollOffset
            ScrollMetrics(
                totalItems = total,
                visibleItems = visible.size,
                fraction = (currentScroll / maxScroll).coerceIn(0f, 1f),
                avgItemSizePx = avgSize,
                viewportPx = viewport.toFloat(),
                scrolling = state.isScrollInProgress,
                show = listIsLong(total, visible.size),
            )
        }
    }
    // Jumps once a frame to the latest finger position.
    var target by remember(state) { mutableStateOf<Pair<Int, Int>?>(null) }
    LaunchedEffect(state) {
        snapshotFlow { target }.filterNotNull().collectLatest { (idx, offset) -> state.scrollToItem(idx, offset) }
    }
    FastScrollbarOverlay(
        metrics = metrics,
        onDragFraction = { frac ->
            val m = metrics
            val maxScroll = max(m.totalItems * m.avgItemSizePx - m.viewportPx, 0f)
            val targetPx = frac * maxScroll
            val targetIdx = (targetPx / m.avgItemSizePx).toInt().coerceIn(0, (m.totalItems - 1).coerceAtLeast(0))
            val targetOffset = (targetPx - targetIdx * m.avgItemSizePx).roundToInt().coerceAtLeast(0)
            target = targetIdx to targetOffset
        },
        modifier = modifier,
    )
}

// Slim, translucent draggable fast-scroll bar for LazyVerticalGrid views.
@Composable
fun LazyGridFastScrollbar(
    state: LazyGridState,
    modifier: Modifier = Modifier,
) {
    val metrics by remember(state) {
        derivedStateOf {
            val info = state.layoutInfo
            val visible = info.visibleItemsInfo
            val total = info.totalItemsCount
            val columns = visible.maxOfOrNull { it.column + 1 }?.coerceAtLeast(1) ?: 1
            val totalRows = ((total + columns - 1) / columns).coerceAtLeast(1)
            val avgRowHeight = if (visible.isNotEmpty()) {
                visible.sumOf { it.size.height }.toFloat() / visible.size.toFloat()
            } else {
                1f
            }.coerceAtLeast(1f)
            val viewport = (info.viewportEndOffset - info.viewportStartOffset).coerceAtLeast(1)
            val maxScroll = max(totalRows * avgRowHeight - viewport, 1f)
            val currentRow = state.firstVisibleItemIndex / columns
            val currentScroll = currentRow * avgRowHeight + state.firstVisibleItemScrollOffset
            ScrollMetrics(
                totalItems = total,
                visibleItems = visible.size,
                fraction = (currentScroll / maxScroll).coerceIn(0f, 1f),
                avgItemSizePx = avgRowHeight,
                viewportPx = viewport.toFloat(),
                scrolling = state.isScrollInProgress,
                show = listIsLong(total, visible.size),
                columns = columns,
            )
        }
    }
    var target by remember(state) { mutableStateOf<Pair<Int, Int>?>(null) }
    LaunchedEffect(state) {
        snapshotFlow { target }.filterNotNull().collectLatest { (idx, offset) -> state.scrollToItem(idx, offset) }
    }
    FastScrollbarOverlay(
        metrics = metrics,
        onDragFraction = { frac ->
            val m = metrics
            val columns = m.columns.coerceAtLeast(1)
            val totalRows = ((m.totalItems + columns - 1) / columns).coerceAtLeast(1)
            val maxScroll = max(totalRows * m.avgItemSizePx - m.viewportPx, 0f)
            val targetPx = frac * maxScroll
            val targetRow = (targetPx / m.avgItemSizePx).toInt().coerceIn(0, (totalRows - 1).coerceAtLeast(0))
            val targetIdx = (targetRow * columns).coerceIn(0, (m.totalItems - 1).coerceAtLeast(0))
            val targetOffset = (targetPx - targetRow * m.avgItemSizePx).roundToInt().coerceAtLeast(0)
            target = targetIdx to targetOffset
        },
        modifier = modifier,
    )
}

// The same bar for one long scrolling column, such as a text file.
@Composable
fun ScrollStateFastScrollbar(
    state: ScrollState,
    modifier: Modifier = Modifier,
) {
    val metrics by remember(state) {
        derivedStateOf {
            val viewport = state.viewportSize.coerceAtLeast(1)
            // Int.MAX_VALUE means the content is not measured yet.
            val max = state.maxValue.takeIf { it != Int.MAX_VALUE } ?: 0
            ScrollMetrics(
                totalItems = (viewport.toLong() + max).coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                visibleItems = viewport,
                fraction = if (max > 0) (state.value.toFloat() / max).coerceIn(0f, 1f) else 0f,
                avgItemSizePx = 1f,
                viewportPx = viewport.toFloat(),
                scrolling = state.isScrollInProgress,
                show = max > viewport / 2,
            )
        }
    }
    var target by remember(state) { mutableStateOf<Int?>(null) }
    LaunchedEffect(state) {
        snapshotFlow { target }.filterNotNull().collectLatest { state.scrollTo(it) }
    }
    FastScrollbarOverlay(
        metrics = metrics,
        onDragFraction = { frac -> target = (frac * state.maxValue.coerceAtLeast(0)).roundToInt() },
        modifier = modifier,
    )
}

private fun listIsLong(total: Int, visible: Int) = total >= 8 && visible > 0 && total > visible

private data class ScrollMetrics(
    val totalItems: Int,
    val visibleItems: Int,
    val fraction: Float,
    val avgItemSizePx: Float,
    val viewportPx: Float,
    val scrolling: Boolean,
    val show: Boolean,
    val columns: Int = 1,
)

@Composable
private fun FastScrollbarOverlay(
    metrics: ScrollMetrics,
    onDragFraction: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!metrics.show) return

    val density = LocalDensity.current
    var trackHeightPx by remember { mutableIntStateOf(0) }
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    var visible by remember { mutableStateOf(false) }

    LaunchedEffect(metrics.scrolling, dragging) {
        if (metrics.scrolling || dragging) {
            visible = true
        } else {
            delay(1_100L)
            visible = false
        }
    }

    val smoothListFraction by animateFloatAsState(
        targetValue = metrics.fraction,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = Spring.DampingRatioNoBouncy),
        label = "scrollFraction",
    )
    val activeFraction = if (dragging) dragFraction else smoothListFraction

    val thumbHeightDp = remember(metrics.totalItems, metrics.visibleItems) {
        val ratio = (metrics.visibleItems.toFloat() / metrics.totalItems.toFloat()).coerceIn(0.06f, 0.25f)
        (ratio * 260f).coerceIn(44f, 76f).dp
    }
    val thumbWidthDp by animateDpAsState(
        targetValue = if (dragging) 6.dp else 4.dp,
        animationSpec = tween(durationMillis = 140),
        label = "thumbWidth",
    )
    val barAlpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(durationMillis = if (visible) 120 else 320),
        label = "barAlpha",
    )

    val thumbHeightPx = with(density) { thumbHeightDp.toPx() }
    val usableTrackPx = (trackHeightPx - thumbHeightPx).coerceAtLeast(1f)
    val thumbOffsetY = (activeFraction * usableTrackPx).roundToInt()

    Box(
        modifier = modifier
            .fillMaxHeight()
            .padding(vertical = 8.dp)
            .onSizeChanged { trackHeightPx = it.height },
        contentAlignment = Alignment.TopEnd,
    ) {
        // Only the visible thumb takes touches, so row menus stay tappable.
        val grabSlopPx = with(density) { 16.dp.toPx() }.roundToInt()
        // Last grab area position, to find the finger on the track.
        val grabTop = remember { IntArray(1) }
        val currentFraction by rememberUpdatedState(activeFraction)
        val dragTo by rememberUpdatedState(onDragFraction)
        Box(
            modifier = Modifier
                .offset {
                    grabTop[0] = (thumbOffsetY - grabSlopPx).coerceAtLeast(0)
                    IntOffset(0, grabTop[0])
                }
                .width(32.dp)
                .height(thumbHeightDp + 32.dp)
                .then(
                    if (visible || dragging) {
                        // A drag from the edge moves the list instead of going back.
                        Modifier.systemGestureExclusion().pointerInput(metrics.totalItems, usableTrackPx, thumbHeightPx) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                // The finger keeps its spot on the thumb, so nothing jumps.
                                val grip = (grabTop[0] + down.position.y) - currentFraction * usableTrackPx
                                dragFraction = currentFraction
                                dragging = true
                                visible = true
                                down.consume()
                                // Ends even if the list changes mid-drag, so it never sticks.
                                try {
                                    do {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull { it.pressed }
                                        if (change != null) {
                                            val onTrack = grabTop[0] + change.position.y
                                            dragFraction = ((onTrack - grip) / usableTrackPx).coerceIn(0f, 1f)
                                            dragTo(dragFraction)
                                            change.consume()
                                        }
                                    } while (event.changes.any { it.pressed })
                                } finally {
                                    dragging = false
                                }
                            }
                        }
                    } else {
                        Modifier
                    },
                ),
        )

        Box(
            modifier = Modifier
                .offset { IntOffset(0, thumbOffsetY) }
                .padding(end = 3.dp)
                .alpha(barAlpha)
                .width(thumbWidthDp)
                .height(thumbHeightDp)
                .clip(CircleShape)
                .background(
                    if (dragging) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
                    } else {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.24f)
                    },
                ),
        )
    }
}
