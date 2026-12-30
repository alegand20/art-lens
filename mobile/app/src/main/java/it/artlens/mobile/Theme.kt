package it.artlens.mobile

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** The colours of the whole app, light or dark as chosen in the phone settings. */
@Composable
fun ArtLensTheme(content: @Composable () -> Unit) =
    MaterialTheme(if (isSystemInDarkTheme()) DARK else LIGHT, content = content)

private val LIGHT = lightColorScheme(
    primary = Color(0xFF185FA5),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCEBFA),
    onPrimaryContainer = Color(0xFF0B3D6E),
    secondary = Color(0xFF185FA5),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDCEBFA),
    onSecondaryContainer = Color(0xFF0B3D6E),
    error = Color(0xFFA32D2D),
    onError = Color.White,
    errorContainer = Color(0xFFFBE3E3),
    onErrorContainer = Color(0xFF7A1F1F),
    background = Color.White,
    onBackground = Color(0xFF191919),
    surface = Color.White,
    onSurface = Color(0xFF191919),
    surfaceVariant = Color(0xFFE8EAED),
    onSurfaceVariant = Color(0xFF55585C),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF7F8F9),
    surfaceContainer = Color(0xFFF2F4F6),
    surfaceContainerHigh = Color(0xFFECEEF1),
    surfaceContainerHighest = Color(0xFFF2F4F6),
    outline = Color(0xFF74777B),
    outlineVariant = Color(0xFFD1D4D8),
)

private val DARK = darkColorScheme(
    primary = Color(0xFF9CCAF7),
    onPrimary = Color(0xFF06315A),
    primaryContainer = Color(0xFF1B4872),
    onPrimaryContainer = Color(0xFFDCEBFA),
    secondary = Color(0xFF9CCAF7),
    onSecondary = Color(0xFF06315A),
    secondaryContainer = Color(0xFF1B4872),
    onSecondaryContainer = Color(0xFFDCEBFA),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF5C1414),
    errorContainer = Color(0xFF7A1F1F),
    onErrorContainer = Color(0xFFFFE1DE),
    background = Color(0xFF121416),
    onBackground = Color(0xFFE6E7E9),
    surface = Color(0xFF121416),
    onSurface = Color(0xFFE6E7E9),
    surfaceVariant = Color(0xFF3A3E42),
    onSurfaceVariant = Color(0xFFBCC0C5),
    surfaceContainerLowest = Color(0xFF0D0F10),
    surfaceContainerLow = Color(0xFF181B1D),
    surfaceContainer = Color(0xFF1E2124),
    surfaceContainerHigh = Color(0xFF282C2F),
    surfaceContainerHighest = Color(0xFF23272A),
    outline = Color(0xFF8E9297),
    outlineVariant = Color(0xFF44484C),
)

/** For the labels of the results. The words say the same thing, for who does not tell the colours apart. */
class BadgeColors private constructor(val container: Color, val content: Color) {
    companion object {
        val found: BadgeColors
            @Composable get() = if (isSystemInDarkTheme()) FOUND_DARK else FOUND_LIGHT
        val uncertain: BadgeColors
            @Composable get() = if (isSystemInDarkTheme()) UNCERTAIN_DARK else UNCERTAIN_LIGHT

        private val FOUND_LIGHT = BadgeColors(Color(0xFFE1F5EE), Color(0xFF0B5A46))
        private val FOUND_DARK = BadgeColors(Color(0xFF0F4F3E), Color(0xFFC9F0E2))
        private val UNCERTAIN_LIGHT = BadgeColors(Color(0xFFFAEEDA), Color(0xFF754409))
        private val UNCERTAIN_DARK = BadgeColors(Color(0xFF5E3A0C), Color(0xFFFBE3BF))
    }
}
