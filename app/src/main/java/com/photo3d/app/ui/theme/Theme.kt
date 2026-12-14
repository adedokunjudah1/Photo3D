package com.photo3d.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Design tokens. One place for every colour, text style, spacing and shape value,
 * so the screens stay consistent and are easy to restyle.
 */
object Pal {
    val Bg = Color(0xFF0A0B0E)
    val Surface = Color(0xFF14161C)
    val SurfaceHigh = Color(0xFF1B1F26)
    val Panel = Color(0xF216191F)
    val Stroke = Color(0xFF2A3038)
    val TextPrimary = Color(0xFFE7ECEF)
    val TextSecondary = Color(0xFFA7B0BA)
    val TextMuted = Color(0xFF7C8794)
    val Accent = Color(0xFF7EF0C4)
    val AccentInk = Color(0xFF06251B)
    val AccentSoft = Color(0xFF263230)
    val Cool = Color(0xFF9EC7FF)
}

object Space {
    val xxs = 2.dp
    val xs = 4.dp
    val s = 8.dp
    val m = 12.dp
    val l = 16.dp
    val xl = 22.dp
    val xxl = 32.dp
}

object Radii {
    val button = RoundedCornerShape(16.dp)
    val control = RoundedCornerShape(12.dp)
    val panel = RoundedCornerShape(22.dp)
    val chip = RoundedCornerShape(30.dp)
}

object Sizes {
    /** Android asks for at least 48 dp of touch area. Every tap target uses this. */
    val touch = 48.dp
    val button = 52.dp
    val badge = 34.dp
}

val Photo3DTypography = Typography(
    displaySmall = TextStyle(
        fontSize = 26.sp,
        lineHeight = 32.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.4).sp,
    ),
    titleLarge = TextStyle(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 21.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 17.sp),
    labelLarge = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
)

private val Scheme = darkColorScheme(
    primary = Pal.Accent,
    onPrimary = Pal.AccentInk,
    secondary = Pal.Cool,
    onSecondary = Color(0xFF0A1A2A),
    background = Pal.Bg,
    onBackground = Pal.TextPrimary,
    surface = Pal.Surface,
    onSurface = Pal.TextPrimary,
    surfaceVariant = Pal.SurfaceHigh,
    onSurfaceVariant = Pal.TextSecondary,
    outline = Pal.Stroke,
)

private val Photo3DShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
)

@Composable
fun Photo3DTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = Scheme,
        typography = Photo3DTypography,
        shapes = Photo3DShapes,
        content = content,
    )
}
