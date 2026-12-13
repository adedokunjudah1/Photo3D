package com.photo3d.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Accent = Color(0xFF7EF0C4)
val Cool = Color(0xFF9EC7FF)

private val Scheme = darkColorScheme(
    primary = Accent,
    onPrimary = Color(0xFF06251B),
    secondary = Cool,
    onSecondary = Color(0xFF0A1A2A),
    background = Color(0xFF0A0B0E),
    onBackground = Color(0xFFE7ECEF),
    surface = Color(0xFF14161C),
    onSurface = Color(0xFFE7ECEF),
    surfaceVariant = Color(0xFF1C1F27),
    onSurfaceVariant = Color(0xFFA7B0BA),
    outline = Color(0xFF2A3038),
)

@Composable
fun Photo3DTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Scheme, content = content)
}
