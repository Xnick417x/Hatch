package io.github.xnick417x.hatch.feature.browser

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs

// The item under a finger; [inside] is false when it is only the nearest one.
internal data class Touched(val key: Any, val inside: Boolean)

private val EDGE = 72.dp
private val EDGE_SPEED = 900.dp

// Holding an item and sliding on selects everything up to the finger.
@Composable
internal fun Modifier.dragSelect(state: LazyListState, keys: List<String>, selection: Set<String>, onSelect: (Set<String>) -> Unit): Modifier =
    dragSelect(state, keys, selection, onSelect) { p ->
        val y = p.y + state.layoutInfo.viewportStartOffset
        state.layoutInfo.visibleItemsInfo.minByOrNull { outside(y, it.offset, it.size) }
            ?.let { Touched(it.key, outside(y, it.offset, it.size) == 0f) }
    }

// [side] is the grid's own padding at the left, which its offsets leave out.
@Composable
internal fun Modifier.dragSelect(state: LazyGridState, side: Dp, keys: List<String>, selection: Set<String>, onSelect: (Set<String>) -> Unit): Modifier =
    dragSelect(state, keys, selection, onSelect) { p ->
        val x = p.x - side.toPx()
        val y = p.y + state.layoutInfo.viewportStartOffset
        state.layoutInfo.visibleItemsInfo
            .minWithOrNull(compareBy({ outside(y, it.offset.y, it.size.height) }, { outside(x, it.offset.x, it.size.width) }))
            ?.let { Touched(it.key, outside(y, it.offset.y, it.size.height) == 0f && outside(x, it.offset.x, it.size.width) == 0f) }
    }

private fun outside(at: Float, start: Int, size: Int): Float = when {
    at < start -> start - at
    at > start + size -> at - start - size
    else -> 0f
}

// What was selected before, and everything between the two items, in either direction.
internal fun dragSelection(before: Set<String>, keys: List<String>, from: String, to: String): Set<String>? {
    val a = keys.indexOf(from)
    val b = keys.indexOf(to)
    if (a < 0 || b < 0) return null
    return before + keys.subList(minOf(a, b), maxOf(a, b) + 1)
}

// Pixels a second to scroll: faster the closer the finger is to the edge, zero away from it.
internal fun edgeScroll(y: Float, height: Int, edge: Float, full: Float): Float = when {
    y < edge -> -full * ((edge - y) / edge).coerceAtMost(1f)
    y > height - edge -> full * ((y - height + edge) / edge).coerceAtMost(1f)
    else -> 0f
}

@Composable
private fun Modifier.dragSelect(
    scroll: ScrollableState,
    keys: List<String>,
    selection: Set<String>,
    onSelect: (Set<String>) -> Unit,
    touched: Density.(Offset) -> Touched?,
): Modifier {
    val keysNow by rememberUpdatedState(keys)
    val selectionNow by rememberUpdatedState(selection)
    val select by rememberUpdatedState(onSelect)
    val drag = remember(scroll) { Drag() }
    val density = LocalDensity.current
    val slop = LocalViewConfiguration.current.touchSlop

    fun reach(p: Offset) {
        val hit = density.touched(p) ?: return
        // The toolbar can cover the held item; until the finger moves up or down, it still counts.
        val to = if (!hit.inside && abs(p.y - drag.start) <= slop) drag.from else hit.key as? String ?: return
        if (to == drag.to) return
        dragSelection(drag.before, keysNow, drag.from, to)?.let {
            drag.to = to
            select(it)
        }
    }

    // Near the top or bottom edge the list scrolls on, selecting as it goes.
    LaunchedEffect(drag, drag.active) {
        if (!drag.active) return@LaunchedEffect
        val edge = with(density) { EDGE.toPx() }
        val full = with(density) { EDGE_SPEED.toPx() }
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val speed = edgeScroll(drag.at.y, drag.height, edge, full)
            val moved = drag.at.y - drag.start
            // Only towards the finger's way: a hold that starts near an edge stays put.
            if (abs(moved) > slop && speed * moved > 0f && scroll.scrollBy(speed * (now - last) / 1e9f) != 0f) reach(drag.at)
            last = now
        }
    }

    return onSizeChanged { drag.height = it.height }.pointerInput(drag) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val before = selectionNow
            val from = touched(down.position)?.takeIf { it.inside }?.key as? String
            if (from == null || from !in keysNow) return@awaitEachGesture
            if (!staysDown(down)) return@awaitEachGesture
            drag.before = before
            drag.from = from
            drag.to = null
            drag.start = down.position.y
            try {
                while (true) {
                    val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                    drag.at = change.position
                    if (!drag.active && (change.position - down.position).getDistance() > viewConfiguration.touchSlop) drag.active = true
                    if (drag.active) {
                        // Taken here, so neither the list scrolls nor the item is tapped.
                        change.consume()
                        reach(change.position)
                    }
                    if (change.changedToUpIgnoreConsumed()) break
                }
            } finally {
                drag.active = false
            }
        }
    }
}

// Compose's own long press check gives up here, since the row has already taken the touch.
private suspend fun AwaitPointerEventScope.staysDown(down: PointerInputChange): Boolean =
    withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
        while (true) {
            val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
            if (change.changedToUpIgnoreConsumed() || (change.position - down.position).getDistance() > viewConfiguration.touchSlop) break
        }
        false
    } ?: true

private class Drag {
    var active by mutableStateOf(false)
    var at = Offset.Zero
    var start = 0f
    var height = 0
    var before: Set<String> = emptySet()
    var from = ""
    var to: String? = null
}
