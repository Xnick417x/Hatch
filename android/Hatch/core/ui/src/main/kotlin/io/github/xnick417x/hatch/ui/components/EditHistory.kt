package io.github.xnick417x.hatch.ui.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

// Undo and redo as snapshots; quick typing in one place is one step.
class EditHistory<T>(
    private val weigh: (T) -> Int,
    private val budget: Int,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private val undos = ArrayDeque<T>()
    private val redos = ArrayDeque<T>()
    private var weight = 0L
    private var lastAt = 0L
    private var groupFrom = 0L
    private var groupKey: Any? = null
    var canUndo by mutableStateOf(false)
        private set
    var canRedo by mutableStateOf(false)
        private set

    // Call before a change; a null key never joins the step before it.
    fun before(key: Any?, snapshot: () -> T) {
        val now = clock()
        val joins = key != null && key == groupKey && undos.isNotEmpty() && now - lastAt < GAP && now - groupFrom < LONGEST
        lastAt = now
        groupKey = key
        while (redos.isNotEmpty()) weight -= weigh(redos.removeLast())
        if (!joins) {
            groupFrom = now
            push(undos, snapshot())
        }
        refresh()
    }

    fun undo(current: T): T? = step(undos, redos, current)

    fun redo(current: T): T? = step(redos, undos, current)

    fun clear() {
        undos.clear()
        redos.clear()
        weight = 0
        groupKey = null
        refresh()
    }

    private fun step(from: ArrayDeque<T>, to: ArrayDeque<T>, current: T): T? {
        val state = from.removeLastOrNull() ?: return null
        weight -= weigh(state)
        push(to, current)
        groupKey = null
        refresh()
        return state
    }

    private fun push(into: ArrayDeque<T>, state: T) {
        into.addLast(state)
        weight += weigh(state)
        // The oldest steps go first when memory or the step count runs out.
        while ((weight > budget || undos.size + redos.size > STEPS) && undos.size > 1) weight -= weigh(undos.removeFirst())
    }

    private fun refresh() {
        canUndo = undos.isNotEmpty()
        canRedo = redos.isNotEmpty()
    }

    private companion object {
        const val GAP = 1_500L
        const val LONGEST = 5_000L
        const val STEPS = 300
    }
}
