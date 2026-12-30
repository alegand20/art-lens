package it.artlens.mobile

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density

/** Only for lines that must not be cut nor wrap: the text grows less than what the phone asks for. */
@Composable
fun CompactText(content: @Composable () -> Unit) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, minOf(density.fontScale, MAX_SCALE)), content)
}

private const val MAX_SCALE = 1.2f
