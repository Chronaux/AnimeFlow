package dev.animeflow.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Fixed colours keep the same contrast over artwork regardless of the phone's wallpaper.
val PageBg = Color(0xFF090D19)
val SurfaceOne = Color(0xFF131A2B)
val SurfaceTwo = Color(0xFF202A41)
val Accent = Color(0xFF60F1CE)
val Muted = Color(0xFFADB8D0)
internal val Ink = Color(0xFFF4F6FF)
internal val Aqua = Color(0xFF1BCDCF)
internal val Indigo = Color(0xFF7782FF)
internal val Iris = Color(0xFFB4BCFF)
internal val Selection = Color(0xFF143638)
internal val Hairline = Color(0xFF2A344B)
internal val Rating = Color(0xFFFFD18B)
internal val Warning = Color(0xFFFFA29E)
internal val OnVideo = PageBg.copy(alpha = .77f)
internal val RadiusSmall = RoundedCornerShape(10.dp)
internal val RadiusMedium = RoundedCornerShape(15.dp)
internal val RadiusLarge = RoundedCornerShape(22.dp)
internal val SheetShape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)

private val palette = darkColorScheme(
    primary = Accent, onPrimary = PageBg, primaryContainer = Selection, onPrimaryContainer = Accent,
    secondary = Iris, onSecondary = PageBg, secondaryContainer = SurfaceTwo, onSecondaryContainer = Ink,
    tertiary = Rating, onTertiary = PageBg, tertiaryContainer = Color(0xFF45321F), onTertiaryContainer = Rating,
    inversePrimary = Color(0xFF006958), inverseSurface = Ink, inverseOnSurface = PageBg,
    background = PageBg, onBackground = Ink, surface = PageBg, onSurface = Ink,
    surfaceVariant = SurfaceTwo, onSurfaceVariant = Muted, surfaceTint = Color.Transparent,
    surfaceContainerLowest = PageBg, surfaceContainerLow = Color(0xFF101626),
    surfaceContainer = SurfaceOne, surfaceContainerHigh = SurfaceOne, surfaceContainerHighest = SurfaceTwo,
    surfaceDim = PageBg, surfaceBright = SurfaceTwo, outline = Color(0xFF73819D), outlineVariant = Hairline,
    error = Warning, onError = PageBg, errorContainer = Color(0xFF46262F), onErrorContainer = Warning
)

private fun type(size: Int, line: Int, weight: FontWeight = FontWeight.Normal, tracking: Float = 0f) =
    TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = weight, fontSize = size.sp,
        lineHeight = line.sp, letterSpacing = tracking.sp)

private val typography = Typography(
    headlineLarge = type(30, 36, FontWeight.ExtraBold, -.9f),
    headlineMedium = type(26, 32, FontWeight.Bold, -.65f),
    headlineSmall = type(23, 29, FontWeight.Bold, -.55f),
    titleLarge = type(20, 26, FontWeight.Bold, -.4f),
    titleMedium = type(17, 22, FontWeight.Bold, -.25f),
    titleSmall = type(15, 20, FontWeight.SemiBold, -.1f),
    bodyLarge = type(15, 21), bodyMedium = type(14, 20), bodySmall = type(12, 17),
    labelLarge = type(14, 19, FontWeight.SemiBold), labelMedium = type(12, 16, FontWeight.Medium),
    labelSmall = type(11, 15, FontWeight.Medium, .15f)
)
private val shapes = Shapes(extraSmall = RoundedCornerShape(7.dp), small = RadiusSmall,
    medium = RadiusMedium, large = RadiusLarge, extraLarge = RoundedCornerShape(26.dp))

@Composable
fun AnimeFlowTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = palette, typography = typography, shapes = shapes, content = content)
}
