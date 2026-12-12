package io.github.xnick417x.hatch.engine

import android.icu.text.MeasureFormat
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import java.util.Locale

// Time left from the rate over the last 10 s, held steady while it agrees.
class TimeLeft {
    private val points = ArrayDeque<Pair<Long, Long>>()
    private var shownEnd: Long? = null

    // Seconds left, or null while there is no fair estimate yet.
    fun update(nowNanos: Long, done: Long, total: Long): Long? {
        points.addLast(nowNanos to done)
        while (points.size > 2 && nowNanos - points.first().first > WINDOW) points.removeFirst()
        val (t0, d0) = points.first()
        val span = nowNanos - t0
        if (total <= 0 || done >= total || span < MIN_SPAN) return hide()
        val mid = points.minBy { kotlin.math.abs(it.first - (t0 + span / 2)) }
        val older = rate(t0, d0, mid.first, mid.second)
        val newer = rate(mid.first, mid.second, nowNanos, done)
        // Halves more than twice apart: the speed is still settling.
        if (older <= 0.0 || newer <= 0.0 || older / newer > 2 || newer / older > 2) return hide()
        val perNano = (done - d0).toDouble() / span
        val end = nowNanos + ((total - done) / perNano).toLong()
        val kept = shownEnd?.takeIf { kotlin.math.abs(it - end) <= HOLD } ?: end
        shownEnd = kept
        return ((kept - nowNanos) / 1_000_000_000L).coerceAtLeast(0)
    }

    private fun hide(): Long? {
        shownEnd = null
        return null
    }

    private fun rate(t0: Long, d0: Long, t1: Long, d1: Long): Double =
        if (t1 <= t0) 0.0 else (d1 - d0).toDouble() / (t1 - t0)

    private companion object {
        const val WINDOW = 10_000_000_000L
        const val MIN_SPAN = 5_000_000_000L
        const val HOLD = 10_000_000_000L
    }
}

// "1 hr, 5 min"; ICU picks the unit names for the language.
fun durationText(seconds: Long, locale: Locale = Locale.getDefault()): String {
    if (seconds < 0) return ""
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    val s = seconds % 60
    val format = MeasureFormat.getInstance(locale, MeasureFormat.FormatWidth.SHORT)
    return when {
        h > 0 -> format.formatMeasures(Measure(h, MeasureUnit.HOUR), Measure(m, MeasureUnit.MINUTE))
        m > 0 -> format.formatMeasures(Measure(m, MeasureUnit.MINUTE))
        else -> format.formatMeasures(Measure(s, MeasureUnit.SECOND))
    }
}
