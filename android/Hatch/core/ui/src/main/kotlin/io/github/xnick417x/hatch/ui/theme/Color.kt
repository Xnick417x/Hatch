package io.github.xnick417x.hatch.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

// Hatch's green, used unless dynamic color or HatchZip's yellow is on.

internal val LightScheme: ColorScheme = lightColorScheme(
    primary = Color(0xFF226A4C),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFAAF2CC),
    onPrimaryContainer = Color(0xFF002113),
    secondary = Color(0xFF4D6357),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD0E8D8),
    onSecondaryContainer = Color(0xFF0A1F16),
    tertiary = Color(0xFF3D6473),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFC0E9FB),
    onTertiaryContainer = Color(0xFF001F29),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    background = Color(0xFFF5FBF5),
    onBackground = Color(0xFF171D19),
    surface = Color(0xFFF5FBF5),
    onSurface = Color(0xFF171D19),
    surfaceVariant = Color(0xFFDCE5DD),
    onSurfaceVariant = Color(0xFF404943),
    outline = Color(0xFF707973),
    outlineVariant = Color(0xFFC0C9C1),
    scrim = Color(0xFF000000),
    inverseSurface = Color(0xFF2C322E),
    inverseOnSurface = Color(0xFFEDF2EC),
    inversePrimary = Color(0xFF8ED5B0),
    surfaceDim = Color(0xFFD6DBD6),
    surfaceBright = Color(0xFFF5FBF5),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF0F5EF),
    surfaceContainer = Color(0xFFEAEFE9),
    surfaceContainerHigh = Color(0xFFE4EAE4),
    surfaceContainerHighest = Color(0xFFDEE4DE),
)

internal val DarkScheme: ColorScheme = darkColorScheme(
    primary = Color(0xFF8ED5B0),
    onPrimary = Color(0xFF003824),
    primaryContainer = Color(0xFF005236),
    onPrimaryContainer = Color(0xFFAAF2CC),
    secondary = Color(0xFFB4CCBD),
    onSecondary = Color(0xFF20352A),
    secondaryContainer = Color(0xFF364B40),
    onSecondaryContainer = Color(0xFFD0E8D8),
    tertiary = Color(0xFFA5CDDE),
    onTertiary = Color(0xFF063543),
    tertiaryContainer = Color(0xFF244C5A),
    onTertiaryContainer = Color(0xFFC0E9FB),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF0F1511),
    onBackground = Color(0xFFDEE4DE),
    surface = Color(0xFF0F1511),
    onSurface = Color(0xFFDEE4DE),
    surfaceVariant = Color(0xFF404943),
    onSurfaceVariant = Color(0xFFC0C9C1),
    outline = Color(0xFF8A938C),
    outlineVariant = Color(0xFF404943),
    scrim = Color(0xFF000000),
    inverseSurface = Color(0xFFDEE4DE),
    inverseOnSurface = Color(0xFF2C322E),
    inversePrimary = Color(0xFF226A4C),
    surfaceDim = Color(0xFF0F1511),
    surfaceBright = Color(0xFF353B37),
    surfaceContainerLowest = Color(0xFF0A0F0C),
    surfaceContainerLow = Color(0xFF171D19),
    surfaceContainer = Color(0xFF1B211D),
    surfaceContainerHigh = Color(0xFF262B28),
    surfaceContainerHighest = Color(0xFF303632),
)

// Stronger contrast for people who turn on high contrast text or the setting.
internal val LightHighContrastScheme: ColorScheme = LightScheme.copy(
    primary = Color(0xFF003421),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF005438),
    onPrimaryContainer = Color(0xFFFFFFFF),
    secondary = Color(0xFF192E24),
    secondaryContainer = Color(0xFF364B40),
    onSecondaryContainer = Color(0xFFFFFFFF),
    onSurfaceVariant = Color(0xFF000000),
    onSurface = Color(0xFF000000),
    onBackground = Color(0xFF000000),
    outline = Color(0xFF212A25),
    outlineVariant = Color(0xFF3E4641),
    error = Color(0xFF600004),
)

internal val DarkHighContrastScheme: ColorScheme = DarkScheme.copy(
    primary = Color(0xFFBEFFDB),
    onPrimary = Color(0xFF000000),
    primaryContainer = Color(0xFF8ED5B0),
    onPrimaryContainer = Color(0xFF000000),
    secondary = Color(0xFFDEF7E6),
    secondaryContainer = Color(0xFFB1CABA),
    onSecondaryContainer = Color(0xFF000000),
    onSurfaceVariant = Color(0xFFFFFFFF),
    onSurface = Color(0xFFFFFFFF),
    onBackground = Color(0xFFFFFFFF),
    outline = Color(0xFFEAF3EB),
    outlineVariant = Color(0xFFBAC3BC),
    error = Color(0xFFFFECE9),
)

// Upstream HatchZip's yellow, for people who pick it in Settings.
internal val YellowLightScheme: ColorScheme = lightColorScheme(
    primary = Color(0xFF785A00),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFFFDF9E),
    onPrimaryContainer = Color(0xFF261A00),
    secondary = Color(0xFF6B5D3F),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFF5E0BB),
    onSecondaryContainer = Color(0xFF241A04),
    tertiary = Color(0xFF4A6547),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFCCEBC4),
    onTertiaryContainer = Color(0xFF072109),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    background = Color(0xFFFFF8F2),
    onBackground = Color(0xFF1F1B13),
    surface = Color(0xFFFFF8F2),
    onSurface = Color(0xFF1F1B13),
    surfaceVariant = Color(0xFFEDE1CF),
    onSurfaceVariant = Color(0xFF4D4639),
    outline = Color(0xFF7F7667),
    outlineVariant = Color(0xFFD0C5B4),
    scrim = Color(0xFF000000),
    inverseSurface = Color(0xFF343027),
    inverseOnSurface = Color(0xFFF8EFE2),
    inversePrimary = Color(0xFFF2BF48),
    surfaceDim = Color(0xFFE2D9CC),
    surfaceBright = Color(0xFFFFF8F2),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFCF2E5),
    surfaceContainer = Color(0xFFF6EDDF),
    surfaceContainerHigh = Color(0xFFF1E7D9),
    surfaceContainerHighest = Color(0xFFEBE1D4),
)

internal val YellowDarkScheme: ColorScheme = darkColorScheme(
    primary = Color(0xFFF2BF48),
    onPrimary = Color(0xFF3F2E00),
    primaryContainer = Color(0xFF5B4300),
    onPrimaryContainer = Color(0xFFFFDF9E),
    secondary = Color(0xFFD8C4A0),
    onSecondary = Color(0xFF3A2F15),
    secondaryContainer = Color(0xFF52452A),
    onSecondaryContainer = Color(0xFFF5E0BB),
    tertiary = Color(0xFFB0CFAA),
    onTertiary = Color(0xFF1D361C),
    tertiaryContainer = Color(0xFF334D31),
    onTertiaryContainer = Color(0xFFCCEBC4),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF17130B),
    onBackground = Color(0xFFEBE1D4),
    surface = Color(0xFF17130B),
    onSurface = Color(0xFFEBE1D4),
    surfaceVariant = Color(0xFF4D4639),
    onSurfaceVariant = Color(0xFFD0C5B4),
    outline = Color(0xFF999080),
    outlineVariant = Color(0xFF4D4639),
    scrim = Color(0xFF000000),
    inverseSurface = Color(0xFFEBE1D4),
    inverseOnSurface = Color(0xFF343027),
    inversePrimary = Color(0xFF785A00),
    surfaceDim = Color(0xFF17130B),
    surfaceBright = Color(0xFF3E382F),
    surfaceContainerLowest = Color(0xFF110E07),
    surfaceContainerLow = Color(0xFF1F1B13),
    surfaceContainer = Color(0xFF231F17),
    surfaceContainerHigh = Color(0xFF2E2921),
    surfaceContainerHighest = Color(0xFF39342B),
)

internal val YellowLightHighContrastScheme: ColorScheme = YellowLightScheme.copy(
    primary = Color(0xFF3B2A00),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF5E4600),
    onPrimaryContainer = Color(0xFFFFFFFF),
    secondary = Color(0xFF332812),
    secondaryContainer = Color(0xFF52452A),
    onSecondaryContainer = Color(0xFFFFFFFF),
    onSurfaceVariant = Color(0xFF000000),
    onSurface = Color(0xFF000000),
    onBackground = Color(0xFF000000),
    outline = Color(0xFF2E281D),
    outlineVariant = Color(0xFF4B4437),
    error = Color(0xFF600004),
)

internal val YellowDarkHighContrastScheme: ColorScheme = YellowDarkScheme.copy(
    primary = Color(0xFFFFEED3),
    onPrimary = Color(0xFF000000),
    primaryContainer = Color(0xFFF2BF48),
    onPrimaryContainer = Color(0xFF000000),
    secondary = Color(0xFFFFEED3),
    secondaryContainer = Color(0xFFD4C09C),
    onSecondaryContainer = Color(0xFF000000),
    onSurfaceVariant = Color(0xFFFFFFFF),
    onSurface = Color(0xFFFFFFFF),
    onBackground = Color(0xFFFFFFFF),
    outline = Color(0xFFFAEEDC),
    outlineVariant = Color(0xFFCBC1AF),
    error = Color(0xFFFFECE9),
)

// Folder and file type tints, readable on both themes' surfaces.
object FileTints {
    val folderLight = Color(0xFFF2BF48)
    val folderDark = Color(0xFFF2BF48)
    val archiveLight = Color(0xFF7B2CBF)
    val archiveDark = Color(0xFFC084FC)
    val imageLight = Color(0xFF1B6C3A)
    val imageDark = Color(0xFF8DD9A2)
    val videoLight = Color(0xFFB3261E)
    val videoDark = Color(0xFFFFB4AB)
    val pdfLight = Color(0xFFC62828)
    val pdfDark = Color(0xFFEF6C6C)
    val audioLight = Color(0xFF8E3B9C)
    val audioDark = Color(0xFFF2B0FF)
    val documentLight = Color(0xFF1B5FA8)
    val documentDark = Color(0xFFA4C8FF)
    val apkLight = Color(0xFF3A6A00)
    val apkDark = Color(0xFFA8D674)
    val codeLight = Color(0xFF00696E)
    val codeDark = Color(0xFF6FD7DE)
    val unknownIconLight = Color(0xFF2B2930)
    val unknownIconDark = Color(0xFFECEAE6)
}
