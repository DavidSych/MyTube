package dev.mytube.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** YouTube's dark-mode palette. */
object MT {
    val Background = Color(0xFF0F0F0F)
    val Surface = Color(0xFF272727)       // chips, pills, description card
    val SurfaceHigh = Color(0xFF3F3F3F)
    val Divider = Color(0xFF3F3F3F)
    val Text = Color(0xFFF1F1F1)
    val TextSecondary = Color(0xFFAAAAAA)
    val Red = Color(0xFFFF0033)
    val Skeleton = Color(0xFF272727)
}

@Composable
fun MyTubeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = MT.Text,
            onPrimary = MT.Background,
            background = MT.Background,
            onBackground = MT.Text,
            surface = MT.Background,
            onSurface = MT.Text,
            surfaceVariant = MT.Surface,
            onSurfaceVariant = MT.TextSecondary,
        ),
        content = content,
    )
}
