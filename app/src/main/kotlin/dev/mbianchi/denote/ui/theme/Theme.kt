package dev.mbianchi.denote.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Denote's desktop palette (docs/design.md in denote-io/denote): graphite and moss.
private val Dark = darkColorScheme(
    primary = Color(0xFF9FBE85),
    onPrimary = Color(0xFF182015),
    primaryContainer = Color(0xFF283324),
    onPrimaryContainer = Color(0xFFB1CF98),
    secondary = Color(0xFFB1CF98),
    onSecondary = Color(0xFF182015),
    background = Color(0xFF121315),
    onBackground = Color(0xFFE8E5DE),
    surface = Color(0xFF181A1D),
    onSurface = Color(0xFFE8E5DE),
    surfaceVariant = Color(0xFF202327),
    onSurfaceVariant = Color(0xFFAAA9A2),
    surfaceContainer = Color(0xFF1B1D20),
    surfaceContainerHigh = Color(0xFF202327),
    surfaceContainerHighest = Color(0xFF26292E),
    surfaceContainerLow = Color(0xFF17191C),
    outline = Color(0xFF42474E),
    outlineVariant = Color(0xFF30343A),
    error = Color(0xFFE28B86),
    onError = Color(0xFF3B2526),
    errorContainer = Color(0xFF3B2526),
    onErrorContainer = Color(0xFFE28B86),
)

private val Light = lightColorScheme(
    primary = Color(0xFF3F6132),
    onPrimary = Color(0xFFF8F6F1),
    primaryContainer = Color(0xFFDCE7D2),
    onPrimaryContainer = Color(0xFF2B4322),
    secondary = Color(0xFF537642),
    onSecondary = Color(0xFFF8F6F1),
    background = Color(0xFFF8F6F1),
    onBackground = Color(0xFF252722),
    surface = Color(0xFFF8F6F1),
    onSurface = Color(0xFF252722),
    surfaceVariant = Color(0xFFE8E5DE),
    onSurfaceVariant = Color(0xFF51554D),
    surfaceContainer = Color(0xFFF0EDE6),
    surfaceContainerHigh = Color(0xFFE9E6DF),
    surfaceContainerHighest = Color(0xFFDFDCD4),
    surfaceContainerLow = Color(0xFFF2EFE8),
    outline = Color(0xFF8A8D84),
    outlineVariant = Color(0xFFD1CDC3),
    error = Color(0xFF9B2643),
    onError = Color(0xFFF8F6F1),
)

@Composable
fun DenoteTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}
