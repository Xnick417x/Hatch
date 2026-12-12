package io.github.xnick417x.hatch.ui.components

import android.content.Context
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import io.github.xnick417x.hatch.engine.durationText
import io.github.xnick417x.hatch.engine.percentText
import io.github.xnick417x.hatch.ui.R
import java.text.DateFormat
import java.util.Date

// Sizes, dates and durations as people read them, in the device's language.
class Formats(private val context: Context) {
    fun size(bytes: Long): String = Formatter.formatFileSize(context, bytes.coerceAtLeast(0))

    fun shortSize(bytes: Long): String = Formatter.formatShortFileSize(context, bytes.coerceAtLeast(0))

    fun speed(bytesPerSecond: Long): String = context.getString(R.string.ui_speed, shortSize(bytesPerSecond))

    // "5 min. ago" for recent times, a date otherwise.
    fun relative(millis: Long): String {
        if (millis <= 0) return ""
        val now = System.currentTimeMillis()
        return if (now - millis in 0 until DateUtils.WEEK_IN_MILLIS) {
            DateUtils.getRelativeTimeSpanString(millis, now, DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString()
        } else {
            date(millis)
        }
    }

    fun date(millis: Long): String =
        if (millis <= 0) "" else DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(millis))

    fun dateTime(millis: Long): String =
        if (millis <= 0) "" else DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(millis))

    fun duration(seconds: Long): String = durationText(seconds)

    fun percent(fraction: Float): String = percentText(fraction)
}

@Composable
fun rememberFormats(): Formats {
    val context = LocalContext.current
    return remember(context) { Formats(context) }
}
