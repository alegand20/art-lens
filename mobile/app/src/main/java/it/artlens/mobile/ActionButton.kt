package it.artlens.mobile

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The button of the whole app: as wide as its space and always on one line. The text follows the size chosen in the
 * phone settings and gets smaller only when it does not fit.
 *
 * @param main filled, for the most important actions of the screen.
 */
@Composable
fun ActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier.fillMaxWidth(),
    main: Boolean = false,
    enabled: Boolean = true,
) {
    val size = modifier.heightIn(min = 48.dp)
    val padding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
    val content: @Composable () -> Unit = {
        val style = MaterialTheme.typography.labelLarge
        Text(
            text,
            maxLines = 1,
            softWrap = false,
            style = style,
            autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = style.fontSize, stepSize = 0.5.sp),
        )
    }
    if (main) {
        Button(onClick, size, enabled, contentPadding = padding) { content() }
    } else {
        OutlinedButton(onClick, size, enabled, contentPadding = padding) { content() }
    }
}
