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
 * Photo3D colours: deep navy #0A1A3A, gold #FFC700 and white.
 */
object Pal {
    val Navy = Color(0xFF0A1A3A)
    val NavyDeep = Color(0xFF061127)
    val NavyCard = Color(0xFF12264C)
    val NavyHigh = Color(0xFF1A325E)
    val Stroke = Color(0xFF2C4675)
    val Gold = Color(0xFFFFC700)
    val GoldInk = Color(0xFF241A00)
    val GoldSoft = Color(0xFF3A2F0E)
    val White = Color(0xFFFFFFFF)
    val TextPrimary = Color(0xFFFFFFFF)
    val TextSecondary = Color(0xFFB9C6DE)
    val TextMuted = Color(0xFF8A9BB8)
    val Good = Color(0xFF3DDC84)
    val Bad = Color(0xFFFF5A5A)
    val Warn = Color(0xFFFFB020)

    // Old names kept so shared viewer code still compiles.
    val Bg = NavyDeep
    val Surface = Navy
    val SurfaceHigh = NavyCard
    val Panel = NavyCard
    val Accent = Gold
    val AccentInk = GoldInk
    val AccentSoft = GoldSoft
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
    val button = RoundedCornerShape(18.dp)
    val control = RoundedCornerShape(12.dp)
    val panel = RoundedCornerShape(22.dp)
    val chip = RoundedCornerShape(30.dp)
}

object Sizes {
    /** Android asks for at least 48 dp of touch area. Every tap target uses this. */
    val touch = 48.dp
    val button = 56.dp
    val badge = 34.dp
}

val Photo3DTypography = Typography(
    displaySmall = TextStyle(
        fontSize = 26.sp,
        lineHeight = 32.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.3).sp,
    ),
    titleLarge = TextStyle(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 21.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 17.sp),
    labelLarge = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold),
    labelMedium = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
)

private val Scheme = darkColorScheme(
    primary = Pal.Gold,
    onPrimary = Pal.GoldInk,
    secondary = Pal.White,
    onSecondary = Pal.Navy,
    background = Pal.Navy,
    onBackground = Pal.TextPrimary,
    surface = Pal.NavyCard,
    onSurface = Pal.TextPrimary,
    surfaceVariant = Pal.NavyHigh,
    onSurfaceVariant = Pal.TextSecondary,
    outline = Pal.Stroke,
    error = Pal.Bad,
    onError = Pal.White,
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
