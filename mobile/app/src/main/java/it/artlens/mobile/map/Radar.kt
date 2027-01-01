package it.artlens.mobile.map

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import it.artlens.mobile.R
import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.location.Heading
import it.artlens.mobile.location.distanceM
import it.artlens.mobile.nearby.distanceText
import kotlin.math.max

/**
 * The places around the user, without streets: for when the map cannot be loaded. The user is in the middle. What is in
 * front of the camera is up, or the north when the direction is not known.
 *
 * @param shown the place that the user is looking at. It is bigger, and the radar arrives just beyond it.
 * @param onTouch the touched places, none when the touch is on something else.
 */
@Composable
fun Radar(
    user: PointDto,
    heading: Heading?,
    places: List<MapPlace>,
    shown: MapPlace?,
    onTouch: (ids: List<String>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val colors = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    val dot = painterResource(R.drawable.user_position)
    val found = painterResource(R.drawable.pin_found)
    val toFind = painterResource(R.drawable.pin_to_find)
    val stop = painterResource(R.drawable.pin_stop)

    fun pinOf(place: MapPlace) = if (place.found) found else if (place.number != null) stop else toFind

    fun distance(place: MapPlace) = distanceM(user, place.location)
    val range = radarRangeM(if (shown != null) distance(shown) else max(NEAR_M, places.maxOfOrNull(::distance) ?: 0.0))
    val inRange = places.filter { distance(it) <= range }
    val nameStyle = TextStyle(fontSize = NAME_SIZE.sp, color = colors.onSurface)
    val names = remember(inRange, nameStyle, density) {
        val lines = Constraints(maxWidth = with(density) { NAME_WIDTH.toPx() }.toInt())
        inRange.associate { it.id to measurer.measure(it.name, nameStyle, constraints = lines, maxLines = 2) }
    }
    val smallStyle = MaterialTheme.typography.labelMedium.copy(color = colors.onSurfaceVariant)
    val rangeText = measurer.measure(distanceText(range.toDouble(), LocalConfiguration.current.locales[0]), smallStyle)
    val northText = measurer.measure(stringResource(R.string.radar_north), smallStyle)

    val top = remember { Animatable(heading?.degrees?.toFloat() ?: 0f) }
    LaunchedEffect(heading) { top.animateTo(top.value + shortestTurn(top.value, heading?.degrees?.toFloat() ?: 0f)) }

    // The same places for who draws and for the finger. Not a local function: Compose takes two references to it as equal,
    // also when the artworks are others, and the finger would touch the old ones.
    val signs: Density.(Size) -> List<RadarSign> = { area ->
        val circle = circle(area)
        val corner = Rect(Offset(area.width, area.height) - rangeText.size.toSize().toOffset(), rangeText.size.toSize())
        val middle = Rect(circle.center, dot.intrinsicSize.width / 2)
        val pins = inRange.map { place ->
            val size = pinOf(place).intrinsicSize * if (place == shown) SHOWN_SCALE else 1f
            val tip = circle.placeOf(place.location, user, top.value, range)
            place to Rect(tip - Offset(size.width / 2, size.height), size)
        }
        val north = Rect(circle.northAt(top.value), northText.size.toSize().maxDimension / 2)
        val taken = (pins.map { (_, pin) -> pin } + corner + middle + north).toMutableList()
        // The first ones get the room for their name: the one the user is looking at, then the closest.
        pins.sortedBy { (it, _) -> if (it == shown) -1.0 else distance(it) }.map { (place, pin) ->
            val text = names.getValue(place.id)
            val room = roomForName(pin, text.writtenSize(), area.toRect(), taken, gap = 4.dp.toPx())
            room?.let(taken::add)
            RadarSign(place, pin, text, room)
        }
    }

    val currentSigns by rememberUpdatedState(signs)
    val currentOnTouch by rememberUpdatedState(onTouch)
    val description = stringResource(R.string.radar_description)
    Canvas(
        modifier.semantics { contentDescription = description }.pointerInput(Unit) {
            detectTapGestures { finger ->
                val touchable = currentSigns(size.toSize())
                val middles = touchable.map { it.place.id to (it.pin.center.x to it.pin.center.y) }
                val touched = within(TOUCH_REACH_DP.dp.toPx(), finger.x to finger.y, middles)
                    // A name is far from its sign.
                    .ifEmpty { touchable.filter { it.room?.contains(finger) == true }.map { it.place.id } }
                currentOnTouch(touched)
            }
        },
    ) {
        val circle = circle(size)
        for (ring in 1..RADAR_RINGS) {
            drawCircle(colors.outlineVariant, circle.radius * ring / RADAR_RINGS, circle.center, style = Stroke(1.dp.toPx()))
        }
        if (heading != null) drawCone(circle)
        drawText(rangeText, topLeft = Offset(size.width - rangeText.size.width, size.height - rangeText.size.height))
        drawNorth(northText, circle.northAt(top.value), colors.surface)
        val visible = signs(size)
        // The lower ones are in front of the others, as on the map, and the one the user is looking at in front of all.
        visible.sortedWith(compareBy({ it.place == shown }, { it.pin.bottom })).forEach {
            drawSign(it.pin, pinOf(it.place))
            if (!it.place.found && it.place.number != null) drawNumber(it.place.number, it.pin, measurer)
        }
        visible.forEach { drawName(it, halo = colors.surface) }
        drawSign(Rect(circle.center - Offset(dot.intrinsicSize.width, dot.intrinsicSize.height) / 2f, dot.intrinsicSize), dot)
    }
}

/** @property room where the name is written, null when there is none. */
private class RadarSign(val place: MapPlace, val pin: Rect, val name: TextLayoutResult, val room: Rect?)

private fun Density.circle(area: Size) = radarCircle(area, above = 26.dp.toPx(), margin = 12.dp.toPx())

private fun Size.toOffset() = Offset(width, height)

/** On two lines the whole allowed width is counted, also when the words are shorter. */
private fun TextLayoutResult.writtenSize() = Size((0 until lineCount).maxOf(::getLineRight), size.height.toFloat())

/** As wide as the one of the map. */
private fun DrawScope.drawCone(circle: RadarCircle) {
    if (circle.radius == 0f) return
    val blue = Color(USER_BLUE)
    drawArc(
        Brush.radialGradient(listOf(blue.copy(alpha = 0.5f), blue.copy(alpha = 0.08f)), circle.center, circle.radius),
        startAngle = -90f - CONE_DEG / 2,
        sweepAngle = CONE_DEG,
        useCenter = true,
        topLeft = circle.center - Offset(circle.radius, circle.radius),
        size = Size(2 * circle.radius, 2 * circle.radius),
    )
}

/** Always drawn in its own size, then enlarged: a painter remembers only one size, so two of them would be mixed. */
private fun DrawScope.drawSign(place: Rect, painter: Painter) = translate(place.left, place.top) {
    scale(place.width / painter.intrinsicSize.width, pivot = Offset.Zero) { with(painter) { draw(intrinsicSize) } }
}

/** As in [numberedPin]: it grows with the pin, not with the text of the phone. */
private fun DrawScope.drawNumber(number: Int, pin: Rect, measurer: TextMeasurer) {
    val style = TextStyle(fontSize = (pin.width * NUMBER_SIZE).toSp(), color = NUMBER_COLOR, fontWeight = FontWeight.Bold)
    val text = measurer.measure("$number", style)
    drawText(text, topLeft = Offset(pin.center.x, pin.top + pin.height * NUMBER_MIDDLE) - text.size.toSize().toOffset() / 2f)
}

private fun DrawScope.drawNorth(text: TextLayoutResult, place: Offset, background: Color) {
    val size = text.size.toSize()
    drawCircle(background, radius = size.maxDimension / 2 + 1.dp.toPx(), center = place)
    drawText(text, topLeft = place - size.toOffset() / 2f)
}

private fun DrawScope.drawName(sign: RadarSign, halo: Color) {
    val place = sign.room?.topLeft ?: return
    // As on the map: it can be read also over a ring.
    drawText(sign.name, color = halo, topLeft = place, drawStyle = Stroke(3.dp.toPx()))
    drawText(sign.name, topLeft = place, drawStyle = Fill)
}

/** As far as the artworks of the list. */
private const val NEAR_M = 300.0

/** The longest names go on two lines. */
private val NAME_WIDTH = 130.dp
