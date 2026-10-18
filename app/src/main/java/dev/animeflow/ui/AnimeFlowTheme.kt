package dev.animeflow.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val PageBg = Color(0xFF0F0F0F)
val SurfaceOne = Color(0xFF1C1C1C)
val SurfaceTwo = Color(0xFF303030)
val Accent = Color(0xFFFF4554)
val Muted = Color(0xFFAAAAAA)

private val palette = darkColorScheme(
    primary = Accent, onPrimary = Color.White,
    background = PageBg, onBackground = Color(0xFFF1F1F1),
    surface = PageBg, onSurface = Color(0xFFF1F1F1),
    surfaceVariant = SurfaceOne, onSurfaceVariant = Muted,
    secondary = Color(0xFFE7E7E7), onSecondary = PageBg,
    outline = Color(0xFF505050), surfaceContainer = SurfaceOne,
    surfaceContainerHigh = SurfaceTwo
)

@Composable
fun AnimeFlowTheme(content: @Composable () -> Unit) { MaterialTheme(colorScheme = palette, content = content) }
