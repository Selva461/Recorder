package com.example.powerrecorder

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val BrandRed = Color(0xFFE5484D)
val SuccessGreen = Color(0xFF2FBF71)
val WarningAmber = Color(0xFFF0A020)

private val DarkColors = darkColorScheme(
    primary = BrandRed,
    onPrimary = Color.White,
    secondary = Color(0xFF8E9BFF),
    background = Color(0xFF0E0F13),
    onBackground = Color(0xFFECEDF2),
    surface = Color(0xFF0E0F13),
    onSurface = Color(0xFFECEDF2),
    surfaceVariant = Color(0xFF1B1D24),
    onSurfaceVariant = Color(0xFFA6A9B6),
    secondaryContainer = Color(0xFF2A2D3A),
    onSecondaryContainer = Color.White,
    tertiaryContainer = Color(0xFF2E2415),
    onTertiaryContainer = Color(0xFFFFE2B0),
    outline = Color(0xFF3A3D48),
)

private val LightColors = lightColorScheme(
    primary = BrandRed,
    onPrimary = Color.White,
    secondary = Color(0xFF4F5BD5),
    background = Color(0xFFF7F7FA),
    onBackground = Color(0xFF15161A),
    surface = Color(0xFFF7F7FA),
    onSurface = Color(0xFF15161A),
    surfaceVariant = Color(0xFFECEEF3),
    onSurfaceVariant = Color(0xFF5B5F6B),
    secondaryContainer = Color(0xFFDDE0EA),
    onSecondaryContainer = Color(0xFF15161A),
    tertiaryContainer = Color(0xFFFFF1DB),
    onTertiaryContainer = Color(0xFF4A3000),
    outline = Color(0xFFC9CCD6),
)

@Composable
fun AppTheme(dark: Boolean, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (dark) DarkColors else LightColors, content = content)
}
