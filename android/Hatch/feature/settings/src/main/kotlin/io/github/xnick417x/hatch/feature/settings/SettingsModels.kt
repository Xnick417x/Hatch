package io.github.xnick417x.hatch.feature.settings

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToInt

// Free-space control in half GB steps to 20 GB, decimal GB.
object KeepFree {
    const val STEP: Long = 500_000_000L
    const val MAX: Long = 20_000_000_000L

    // Positions on the slider, counting both ends.
    const val POSITIONS: Int = (MAX / STEP).toInt()

    // Rounds to the nearest step inside the range.
    fun snap(bytes: Long): Long {
        val clamped = bytes.coerceIn(0L, MAX)
        return ((clamped + STEP / 2) / STEP * STEP).coerceAtMost(MAX)
    }

    // Slider position for a value, clamped to the ends.
    fun toPosition(bytes: Long): Float = bytes.coerceIn(0L, MAX).toFloat() / STEP

    fun fromPosition(position: Float): Long =
        position.roundToInt().coerceIn(0, POSITIONS).toLong() * STEP

    // One step up or down; odd values snap to a neighbour.
    fun step(bytes: Long, delta: Int): Long {
        if (delta == 0) return bytes
        val base = bytes.coerceIn(0L, MAX)
        val index = if (delta > 0) Math.floorDiv(base, STEP) else Math.floorDiv(base + STEP - 1, STEP)
        return ((index + delta) * STEP).coerceIn(0L, MAX)
    }

    fun canDecrease(bytes: Long): Boolean = bytes > 0L
    fun canIncrease(bytes: Long): Boolean = bytes < MAX

    // The value in gigabytes, as text for the given locale: "2.5", "0", "12".
    fun gigabytes(bytes: Long, locale: Locale): String {
        val gb = BigDecimal(bytes.coerceAtLeast(0L)).divide(BigDecimal(1_000_000_000L), 2, RoundingMode.HALF_UP)
        val format = NumberFormat.getNumberInstance(locale).apply {
            minimumFractionDigits = 0
            maximumFractionDigits = 2
        }
        return format.format(gb)
    }
}

object TrashDays {
    val OPTIONS: List<Int> = listOf(7, 14, 30, 60, 90)
    const val MIN = 1
    const val MAX = 365

    // An unusual stored value stays visible and selected.
    fun optionsFor(current: Int): List<Int> = (OPTIONS + current.coerceIn(MIN, MAX)).distinct().sorted()
}

enum class SettingsCategory { APPEARANCE, EXTRACTION, FILES, NETWORK, PERMISSIONS, ABOUT }

// What the About section shows; gathered once, off the main thread.
data class AboutInfo(
    // Null when the package manager could not tell.
    val appVersion: String?,
    val engineVersion: String,
    val rarIncluded: Boolean,
    val engineAvailable: Boolean,
)
