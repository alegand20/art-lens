package it.artlens.mobile.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import it.artlens.mobile.R

/** The number of a stop, as in the lists. The one on the map is drawn by [numberedPin]. */
@Composable
fun NumberedSign(number: Int) {
    val description = stringResource(R.string.stop_number, number)
    val size = numberSize()
    Box(
        Modifier.size(size).background(Color.White, CircleShape).border(size / 9, TO_FIND_ORANGE, CircleShape)
            .clearAndSetSemantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) { Text("$number", color = NUMBER_COLOR, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold) }
}

/** As large as the text in it. */
@Composable
fun numberSize(): Dp = 28.dp * LocalDensity.current.fontScale

/** MapLibre shows only images: the pin with its number is drawn here once. */
fun Context.numberedPin(number: Int): Bitmap {
    val pin = getDrawable(R.drawable.pin_stop)!!
    val image = Bitmap.createBitmap(pin.intrinsicWidth, pin.intrinsicHeight, Bitmap.Config.ARGB_8888)
    // The size of the image on the screen depends on it.
    image.density = resources.displayMetrics.densityDpi
    val canvas = Canvas(image)
    pin.setBounds(0, 0, image.width, image.height)
    pin.draw(canvas)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = NUMBER_COLOR.toArgb()
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
        textSize = image.width * NUMBER_SIZE
    }
    canvas.drawText("$number", image.width / 2f, image.height * NUMBER_MIDDLE - (paint.ascent() + paint.descent()) / 2, paint)
    return image
}

/** Always dark on white, in both themes: the pins do not change. */
internal val NUMBER_COLOR = Color(0xFF191919)

/** Parts of `pin_stop.xml`: height of the number, and its middle. */
internal const val NUMBER_SIZE = 10f / 28
internal const val NUMBER_MIDDLE = 14f / 36

/** As in `pin_to_find.xml`. */
private val TO_FIND_ORANGE = Color(0xFFE8710A)
