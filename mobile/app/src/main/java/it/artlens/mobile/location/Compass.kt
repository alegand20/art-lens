package it.artlens.mobile.location

import it.artlens.mobile.catalog.ArtworkDto
import it.artlens.mobile.catalog.PointDto
import kotlinx.coroutines.flow.Flow
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * One value of the sensors.
 *
 * @property magneticDeg horizontal direction of the back camera from the magnetic north, null when it points too high or too low.
 * @property accuracyDeg error estimated by the phone, null when the phone does not say it.
 * @property reliable false when Android says that the sensors must be calibrated.
 */
data class CompassReading(val magneticDeg: Double?, val accuracyDeg: Double?, val reliable: Boolean, val takenAt: Duration)

interface CompassSource {
    /** False when the phone does not have the sensors. */
    fun isAvailable(): Boolean

    /** Follows the phone until it is cancelled. */
    fun readings(): Flow<CompassReading>
}

/** From the magnetic north. It becomes a [Heading] only where the position is known. */
data class CameraDirection(val magneticDeg: Double, val accuracyDeg: Double?) {
    /** @param declinationDeg angle between geographic and magnetic north in that place, positive to the east. */
    fun toHeading(declinationDeg: Double) = Heading(normalized(magneticDeg + declinationDeg), accuracyDeg)
}

/** From the geographic north, `[0, 360)`. It orders the candidates, it never proves the identity nor excludes an artwork. */
data class Heading(val degrees: Double, val accuracyDeg: Double?)

sealed interface CompassStatus {
    data object Missing : CompassStatus
    data object Waiting : CompassStatus

    /** The sensors must be calibrated, or their error is too big. */
    data object Unreliable : CompassStatus

    /** Up or down there is no horizontal direction. */
    data object NotHorizontal : CompassStatus
    data class Ready(val direction: CameraDirection) : CompassStatus
}

/** Keeps the last direction in memory only. */
class CompassTracker(private val source: CompassSource, private val now: () -> Duration) {
    @Volatile
    private var latest: CompassReading? = null

    /** Follows the phone until it is cancelled. */
    suspend fun run() {
        if (source.isAvailable()) source.readings().collect { latest = it }
    }

    fun status(): CompassStatus {
        if (!source.isAvailable()) return CompassStatus.Missing
        val reading = latest?.takeIf { now() - it.takenAt <= MAX_AGE } ?: return CompassStatus.Waiting
        return when {
            !reading.reliable || (reading.accuracyDeg ?: 0.0) > MAX_ERROR_DEG -> CompassStatus.Unreliable
            reading.magneticDeg == null -> CompassStatus.NotHorizontal
            else -> CompassStatus.Ready(CameraDirection(reading.magneticDeg, reading.accuracyDeg))
        }
    }

    /** Null when it must not be used. */
    fun direction(): CameraDirection? = (status() as? CompassStatus.Ready)?.direction

    private companion object {
        /** The sensors send many values every second: an older one is from before the app was hidden. */
        val MAX_AGE = 1.seconds

        /** The cloud does not use a direction with a bigger error. */
        const val MAX_ERROR_DEG = 45.0
    }
}

/**
 * The back camera looks along the negative Z axis of the phone. Its direction does not depend on how the phone is turned
 * around that axis, so portrait and landscape give the same value. The usual azimuth of Android is the one of the top side.
 *
 * @param rotation 3x3 matrix of Android, by rows: from the axes of the phone to east, north and up.
 * @return degrees from the north, null when the camera points more than about 70 degrees up or down.
 */
fun cameraDirectionDeg(rotation: FloatArray): Double? {
    val east = -rotation[2].toDouble()
    val north = -rotation[5].toDouble()
    return if (hypot(east, north) < MIN_HORIZONTAL) null else normalized(Math.toDegrees(atan2(east, north)))
}

/** Initial direction from [from] to [to], from the geographic north. */
fun bearingDeg(from: PointDto, to: PointDto): Double {
    val dLon = Math.toRadians(to.lon - from.lon)
    val fromLat = Math.toRadians(from.lat)
    val toLat = Math.toRadians(to.lat)
    val east = sin(dLon) * cos(toLat)
    val north = cos(fromLat) * sin(toLat) - sin(fromLat) * cos(toLat) * cos(dLon)
    return normalized(Math.toDegrees(atan2(east, north)))
}

/**
 * Closest artworks first. An artwork in front of the camera comes before one a little closer but behind the user: the
 * distance grows up to 1.5 times. The cloud uses the same rule. No artwork is removed.
 */
fun List<ArtworkDto>.towards(center: PointDto, heading: Heading?): List<ArtworkDto> = sortedBy { artwork ->
    val point = artwork.location ?: return@sortedBy Double.POSITIVE_INFINITY
    val weight = heading?.let { 1 + 0.25 * (1 - cos(Math.toRadians(bearingDeg(center, point) - it.degrees))) } ?: 1.0
    distanceM(center, point) * weight
}

/** One decimal: the sensors are much less precise. */
private fun normalized(degrees: Double): Double = ((degrees.mod(360.0) * 10).roundToInt() % 3600) / 10.0

/** Cosine of about 70 degrees. PROVISIONAL. */
private const val MIN_HORIZONTAL = 0.34
