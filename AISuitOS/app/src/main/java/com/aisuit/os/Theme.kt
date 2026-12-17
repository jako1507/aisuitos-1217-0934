package com.aisuit.os

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object Palette {
    val bg = Color(0xFF181715)
    val card = Color(0xFF21201D)
    val border = Color(0xFF2D2B27)
    val text = Color(0xFFECEAE4)
    val muted = Color(0xFF9C988F)
    val accent = Color(0xFFD97757)
    val sage = Color(0xFF5C8D6B)
    val danger = Color(0xFFC4604F)
}

private val AiSuitColors = darkColorScheme(
    primary = Palette.accent,
    onPrimary = Palette.bg,
    secondary = Palette.sage,
    onSecondary = Palette.text,
    background = Palette.bg,
    onBackground = Palette.text,
    surface = Palette.card,
    onSurface = Palette.text,
    surfaceVariant = Palette.border,
    onSurfaceVariant = Palette.muted,
    outline = Palette.border,
    error = Palette.danger,
    onError = Palette.text
)

private val AiSuitTypography = Typography(
    headlineMedium = TextStyle(
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.Medium,
        fontSize = 28.sp,
        lineHeight = 34.sp
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.Medium,
        fontSize = 22.sp,
        lineHeight = 28.sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 16.sp,
        lineHeight = 22.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 21.sp
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp
    )
)

@Composable
fun AiSuitTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = AiSuitColors,
        typography = AiSuitTypography,
        content = content
    )
}
