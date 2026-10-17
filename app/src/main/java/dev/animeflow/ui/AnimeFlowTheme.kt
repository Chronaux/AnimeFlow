package dev.animeflow.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val PageBg = Color(0xFF090D16)
val SurfaceOne = Color(0xFF151C2A)
val SurfaceTwo = Color(0xFF1D2738)
val Accent = Color(0xFF85A6FF)
val Muted = Color(0xFF97A5BC)

private val palette = darkColorScheme(
    primary = Accent,
    onPrimary = Color(0xFF071122),
    background = PageBg,
    onBackground = Color(0xFFF2F5FC),
    surface = PageBg,
    onSurface = Color(0xFFF2F5FC),
    surfaceVariant = SurfaceOne,
    onSurfaceVariant = Muted,
    secondary = Color(0xFFBCCAF3),
    outline = Color(0xFF435068)
)

@Composable
fun AnimeFlowTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = palette, content = content)
}
