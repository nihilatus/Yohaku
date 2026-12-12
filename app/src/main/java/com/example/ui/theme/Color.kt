package com.example.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

// Light E-Ink Warm Paper Palette
val PaperBackground = Color(0xFFF7F5F0)
val PaperSurface = Color(0xFFEFECE4)
val PaperSurfaceElevated = Color(0xFFE6E1D6)
val PaperCanvas = Color(0xFFFBF9F5)
val InkBlack = Color(0xFF141413)
val InkCharcoal = Color(0xFF3A3935)
val InkGraphite = Color(0xFF5E5B54)
val PaperHairline = Color(0xFFD6D0C4)
val PaperGridGuide = Color(0xFFE4DEC9)

// Stamp & Status Accents
val VermilionSeal = Color(0xFFB83B2A)
val VermilionContainer = Color(0xFFF6E2DE)
val OnVermilionContainer = Color(0xFF5B160D)

val MossGreen = Color(0xFF2D6A4F)
val MossContainer = Color(0xFFDDECE4)
val OnMossContainer = Color(0xFF123626)

// Dark Night Study Paper Palette
val NightPaperBackground = Color(0xFF161614)
val NightPaperSurface = Color(0xFF201F1C)
val NightPaperSurfaceElevated = Color(0xFF2A2925)
val NightPaperCanvas = Color(0xFF1B1B18)
val NightInkIvory = Color(0xFFEDEAE2)
val NightInkMuted = Color(0xFFA7A39A)
val NightHairline = Color(0xFF34332D)
val NightGridGuide = Color(0xFF292823)

val NightVermilion = Color(0xFFDF6352)
val NightVermilionContainer = Color(0xFF47201B)
val NightMoss = Color(0xFF56AD84)
val NightMossContainer = Color(0xFF193628)

@Immutable
data class EInkExtendedColors(
    val canvasPaper: Color,
    val inkStroke: Color,
    val gridGuide: Color,
    val hairline: Color,
    val vermilion: Color,
    val vermilionContainer: Color,
    val onVermilionContainer: Color,
    val moss: Color,
    val mossContainer: Color,
    val onMossContainer: Color
)

val LightEInkColors = EInkExtendedColors(
    canvasPaper = PaperCanvas,
    inkStroke = InkBlack,
    gridGuide = PaperGridGuide,
    hairline = PaperHairline,
    vermilion = VermilionSeal,
    vermilionContainer = VermilionContainer,
    onVermilionContainer = OnVermilionContainer,
    moss = MossGreen,
    mossContainer = MossContainer,
    onMossContainer = OnMossContainer
)

val DarkEInkColors = EInkExtendedColors(
    canvasPaper = NightPaperCanvas,
    inkStroke = NightInkIvory,
    gridGuide = NightGridGuide,
    hairline = NightHairline,
    vermilion = NightVermilion,
    vermilionContainer = NightVermilionContainer,
    onVermilionContainer = NightInkIvory,
    moss = NightMoss,
    mossContainer = NightMossContainer,
    onMossContainer = NightInkIvory
)

val LocalEInkColors = staticCompositionLocalOf { LightEInkColors }
