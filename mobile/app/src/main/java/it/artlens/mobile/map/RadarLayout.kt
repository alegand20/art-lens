package it.artlens.mobile.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.location.bearingDeg
import it.artlens.mobile.location.distanceM
import it.artlens.mobile.nearby.ON_THE_SPOT_M
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** Where everything is on the radar, in pixels. Nothing here draws, so that it can be tested on the computer. */
data class RadarCircle(val center: Offset, val radius: Float) {

    /**
     * @param topDeg the direction that is up, from the geographic north.
     * @param rangeM what the outer ring is.
     */
    fun placeOf(place: PointDto, user: PointDto, topDeg: Float, rangeM: Int): Offset {
        val distance = distanceM(user, place)
        // Closer than the error of the position: any direction would be invented.
        if (distance < ON_THE_SPOT_M) return center
        val angle = Math.toRadians(bearingDeg(user, place) - topDeg)
        val length = distance / rangeM * radius
        return center + Offset((length * sin(angle)).toFloat(), (-length * cos(angle)).toFloat())
    }

    /** On the outer ring. */
    fun northAt(topDeg: Float): Offset {
        val angle = Math.toRadians(-topDeg.toDouble())
        return center + Offset((radius * sin(angle)).toFloat(), (-radius * cos(angle)).toFloat())
    }
}

/** @param above more than [margin], because a pin is above its place. */
fun radarCircle(area: Size, above: Float, margin: Float): RadarCircle {
    val height = area.height - above - margin
    return RadarCircle(Offset(area.width / 2, above + height / 2), min(area.width / 2 - margin, height / 2).coerceAtLeast(0f))
}

/**
 * The smallest range that arrives there: 150 m, 300 m, 600 m, 1.5 km, 3 km and so on. Each of the [RADAR_RINGS] is then a
 * round number.
 */
fun radarRangeM(farthestM: Double): Int =
    generateSequence(50) { ring -> if (ring.toString().startsWith("2")) ring / 2 * 5 else ring * 2 }
        .map { it * RADAR_RINGS }
        .first { it >= farthestM }

/** The shorter way from a direction to another one, in degrees: from 350 to 10 it is 20, not -340. */
fun shortestTurn(fromDeg: Float, toDeg: Float): Float = (toDeg - fromDeg + 180).mod(360f) - 180

/**
 * Room for a name next to its pin: on the right, on the left, then below. Null when it would cover something else or go out
 * of the [area]: a name is always in the list too.
 *
 * @param pin the space of the sign.
 */
fun roomForName(pin: Rect, name: Size, area: Rect, taken: List<Rect>, gap: Float): Rect? {
    val y = pin.center.y - name.height / 2
    return listOf(
        Offset(pin.right + gap, y),
        Offset(pin.left - gap - name.width, y),
        Offset(pin.center.x - name.width / 2, pin.bottom + gap),
    ).map { Rect(it, name) }.firstOrNull { room ->
        room.left >= area.left && room.top >= area.top && room.right <= area.right && room.bottom <= area.bottom &&
            taken.none { it.overlaps(room) }
    }
}

const val RADAR_RINGS = 3
