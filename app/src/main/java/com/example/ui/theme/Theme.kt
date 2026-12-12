package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.dp

private val LightEInkColorScheme = lightColorScheme(
    primary = InkBlack,
    onPrimary = PaperCanvas,
    primaryContainer = PaperSurfaceElevated,
    onPrimaryContainer = InkBlack,
    secondary = VermilionSeal,
    onSecondary = PaperCanvas,
    secondaryContainer = VermilionContainer,
    onSecondaryContainer = OnVermilionContainer,
    tertiary = MossGreen,
    onTertiary = PaperCanvas,
    tertiaryContainer = MossContainer,
    onTertiaryContainer = OnMossContainer,
    background = PaperBackground,
    onBackground = InkBlack,
    surface = PaperBackground,
    onSurface = InkBlack,
    surfaceVariant = PaperSurface,
    onSurfaceVariant = InkGraphite,
    outline = PaperHairline,
    outlineVariant = PaperGridGuide,
    error = VermilionSeal,
    onError = PaperCanvas,
    errorContainer = VermilionContainer,
    onErrorContainer = OnVermilionContainer
)

private val DarkEInkColorScheme = darkColorScheme(
    primary = NightInkIvory,
    onPrimary = NightPaperBackground,
    primaryContainer = NightPaperSurfaceElevated,
    onPrimaryContainer = NightInkIvory,
    secondary = NightVermilion,
    onSecondary = NightPaperBackground,
    secondaryContainer = NightVermilionContainer,
    onSecondaryContainer = NightInkIvory,
    tertiary = NightMoss,
    onTertiary = NightPaperBackground,
    tertiaryContainer = NightMossContainer,
    onTertiaryContainer = NightInkIvory,
    background = NightPaperBackground,
    onBackground = NightInkIvory,
    surface = NightPaperBackground,
    onSurface = NightInkIvory,
    surfaceVariant = NightPaperSurface,
    onSurfaceVariant = NightInkMuted,
    outline = NightHairline,
    outlineVariant = NightGridGuide,
    error = NightVermilion,
    onError = NightPaperBackground,
    errorContainer = NightVermilionContainer,
    onErrorContainer = NightInkIvory
)

val KoboShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(10.dp),
    large = RoundedCornerShape(14.dp),
    extraLarge = RoundedCornerShape(20.dp)
)

@Composable
fun KoboInkPadTheme(
    darkPaperMode: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkPaperMode) DarkEInkColorScheme else LightEInkColorScheme
    val extendedColors = if (darkPaperMode) DarkEInkColors else LightEInkColors

    CompositionLocalProvider(LocalEInkColors provides extendedColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = KoboTypography,
            shapes = KoboShapes,
            content = content
        )
    }
}
