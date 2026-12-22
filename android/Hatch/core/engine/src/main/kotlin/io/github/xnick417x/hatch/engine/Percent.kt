package io.github.xnick417x.hatch.engine

import java.text.NumberFormat
import java.util.Locale

// "42%" as the language writes it (Turkish "%42", Arabic digits); tenths below 1%.
fun percentText(fraction: Float, locale: Locale = Locale.getDefault()): String {
    // Through text, as 0.42f widens to 0.4199… and would show 41%.
    val f = fraction.coerceIn(0f, 1f).toString().toDouble()
    val format = NumberFormat.getPercentInstance(locale)
    val small = f > 0 && f < 0.01
    format.minimumFractionDigits = if (small) 1 else 0
    format.maximumFractionDigits = if (small) 1 else 0
    format.roundingMode = java.math.RoundingMode.DOWN
    // A tiny start still shows as 0.1%, never 0.0%.
    return format.format(if (small) maxOf(f, 0.001) else f)
}
