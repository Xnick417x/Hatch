package io.github.xnick417x.hatch.ui.theme

import android.app.UiModeManager
import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp

// How the person wants the app to look; the app maps its settings to this.
@Immutable
data class ThemeChoice(
    // Null follows the system.
    val dark: Boolean? = null,
    val dynamicColor: Boolean = true,
    // Upstream HatchZip's yellow instead of Hatch's green.
    val hatchZipYellow: Boolean = false,
    // Black surfaces in dark mode, for OLED screens.
    val pureBlack: Boolean = false,
    // Null follows the system's contrast setting (Android 14 and later).
    val highContrast: Boolean? = null,
)

// The resolved theme, for status bar icons and tints.
@Immutable
data class ResolvedTheme(val dark: Boolean, val dynamic: Boolean)

val LocalResolvedTheme = staticCompositionLocalOf { ResolvedTheme(dark = false, dynamic = false) }

fun supportsDynamicColor(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

private fun systemHighContrast(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return false
    val ui = context.getSystemService(UiModeManager::class.java) ?: return false
    // 0 is standard, 0.5 medium, 1 high.
    return ui.contrast >= 0.75f
}

fun resolveScheme(context: Context, dark: Boolean, choice: ThemeChoice): ColorScheme {
    val highContrast = choice.highContrast ?: systemHighContrast(context)
    val base = when {
        choice.dynamicColor && supportsDynamicColor() && highContrast ->
            if (dark) dynamicDarkHighContrast(context) else dynamicLightHighContrast(context)
        choice.dynamicColor && supportsDynamicColor() ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        choice.hatchZipYellow && highContrast -> if (dark) YellowDarkHighContrastScheme else YellowLightHighContrastScheme
        choice.hatchZipYellow -> if (dark) YellowDarkScheme else YellowLightScheme
        highContrast -> if (dark) DarkHighContrastScheme else LightHighContrastScheme
        else -> if (dark) DarkScheme else LightScheme
    }
    return if (dark && choice.pureBlack) base.toPureBlack() else base
}

// The wallpaper's own colors, as far apart in lightness as the green and yellow high contrast schemes.
@RequiresApi(Build.VERSION_CODES.S)
private fun dynamicLightHighContrast(context: Context): ColorScheme = dynamicLightColorScheme(context).copy(
    primary = Color(context.getColor(android.R.color.system_accent1_800)),
    onPrimary = Color.White,
    primaryContainer = Color(context.getColor(android.R.color.system_accent1_700)),
    onPrimaryContainer = Color.White,
    secondary = Color(context.getColor(android.R.color.system_accent2_800)),
    onSecondary = Color.White,
    secondaryContainer = Color(context.getColor(android.R.color.system_accent2_700)),
    onSecondaryContainer = Color.White,
    onSurfaceVariant = Color.Black,
    onSurface = Color.Black,
    onBackground = Color.Black,
    outline = Color(context.getColor(android.R.color.system_neutral2_800)),
    outlineVariant = Color(context.getColor(android.R.color.system_neutral2_700)),
    error = LightHighContrastScheme.error,
)

@RequiresApi(Build.VERSION_CODES.S)
private fun dynamicDarkHighContrast(context: Context): ColorScheme = dynamicDarkColorScheme(context).copy(
    primary = Color(context.getColor(android.R.color.system_accent1_50)),
    onPrimary = Color.Black,
    primaryContainer = Color(context.getColor(android.R.color.system_accent1_200)),
    onPrimaryContainer = Color.Black,
    secondary = Color(context.getColor(android.R.color.system_accent2_50)),
    onSecondary = Color.Black,
    secondaryContainer = Color(context.getColor(android.R.color.system_accent2_200)),
    onSecondaryContainer = Color.Black,
    onSurfaceVariant = Color.White,
    onSurface = Color.White,
    onBackground = Color.White,
    outline = Color(context.getColor(android.R.color.system_neutral2_50)),
    outlineVariant = Color(context.getColor(android.R.color.system_neutral2_200)),
    error = DarkHighContrastScheme.error,
)

private fun ColorScheme.toPureBlack(): ColorScheme = copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceDim = Color.Black,
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF0B0B0B),
    surfaceContainer = Color(0xFF121212),
    surfaceContainerHigh = Color(0xFF1A1A1A),
    surfaceContainerHighest = Color(0xFF222222),
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

private val Base = Typography()

// Sizes and counts line up in columns.
private fun TextStyle.tabular() = copy(fontFeatureSettings = "tnum")

private val AppTypography = Base.copy(
    labelSmall = Base.labelSmall.tabular(),
    labelMedium = Base.labelMedium.tabular(),
    bodySmall = Base.bodySmall.tabular(),
)

@Composable
fun HatchZipTheme(
    choice: ThemeChoice = ThemeChoice(),
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val dark = choice.dark ?: isSystemInDarkTheme()
    val scheme = remember(context, dark, choice) { resolveScheme(context, dark, choice) }
    CompositionLocalProvider(
        LocalResolvedTheme provides ResolvedTheme(dark, choice.dynamicColor && supportsDynamicColor()),
    ) {
        MaterialTheme(
            colorScheme = scheme,
            typography = AppTypography,
            shapes = AppShapes,
            content = content,
        )
    }
}
