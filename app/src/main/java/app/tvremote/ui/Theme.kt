package app.tvremote.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Colors = darkColorScheme(
    primary = Color(0xFF7C9CFF),
    onPrimary = Color(0xFF0B1020),
    secondary = Color(0xFF9AA3B5),
    background = Color(0xFF0B0D12),
    surface = Color(0xFF14171F),
    surfaceVariant = Color(0xFF1E222C),
    onSurface = Color(0xFFE8EAF0),
    onSurfaceVariant = Color(0xFFB4BAC8),
    error = Color(0xFFFF6B6B),
)

@Composable
fun TvRemoteTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Colors, content = content)
}
