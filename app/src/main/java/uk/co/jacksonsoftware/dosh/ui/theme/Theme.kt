package uk.co.jacksonsoftware.dosh.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val BitcoinOrange = Color(0xFFF7931A)
val SuccessGreen = Color(0xFF3DDC84)
val WarningAmber = Color(0xFFFFC107)

private val colors = darkColorScheme(
    primary = BitcoinOrange,
    onPrimary = Color.Black,
    primaryContainer = Color(0xFF4A2C00),
    onPrimaryContainer = Color(0xFFFFDDB8),
    secondary = Color(0xFFFFB74D),
    onSecondary = Color.Black,
    background = Color(0xFF121212),
    onBackground = Color(0xFFECECEC),
    surface = Color(0xFF1A1A1A),
    onSurface = Color(0xFFECECEC),
    surfaceVariant = Color(0xFF2A2A2A),
    onSurfaceVariant = Color(0xFFB8B8B8),
    surfaceContainer = Color(0xFF222222),
    surfaceContainerHigh = Color(0xFF2A2A2A),
    error = Color(0xFFFF6B6B),
)

@Composable
fun DoshTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colors, content = content)
}
