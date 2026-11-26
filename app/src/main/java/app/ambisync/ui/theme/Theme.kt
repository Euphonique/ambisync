package app.ambisync.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme

val AmbientOrange = Color(0xFFFF8A3D)
val AmbientBlue = Color(0xFF3DA5FF)

private val colors = darkColorScheme(
    primary = AmbientOrange,
    onPrimary = Color(0xFF1A0E05),
    secondary = AmbientBlue,
    onSecondary = Color(0xFF04121F),
    background = Color(0xFF0E1117),
    onBackground = Color(0xFFE7EAF0),
    surface = Color(0xFF161B24),
    onSurface = Color(0xFFE7EAF0),
    surfaceVariant = Color(0xFF1F2633),
    onSurfaceVariant = Color(0xFFAEB6C4),
)

@Composable
fun AmbiSyncTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colors, content = content)
}
