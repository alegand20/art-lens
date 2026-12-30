package it.artlens.mobile.location

import it.artlens.mobile.catalog.LocalCatalog
import it.artlens.mobile.catalog.PointDto
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.time.Duration
import kotlin.time.DurationUnit

/**
 * @property accuracyM error estimated by Android, in metres.
 * @property takenAt time since the phone was turned on: unlike the clock, it never jumps.
 * @property simulated true when Android says that another app invents the position. The emulator does not say it.
 */
data class PhonePosition(val point: PointDto, val accuracyM: Double, val takenAt: Duration, val simulated: Boolean)

/**
 * Where the photographed artwork is expected to be. It selects the candidates, it never proves the identity.
 *
 * @property errorM possible error of [center], already included in [radiusM].
 */
data class SearchArea(val center: PointDto, val radiusM: Double, val errorM: Double, val simulated: Boolean)

/** An old position gets worse, because in the meantime the user may have walked. */
fun PhonePosition.errorM(now: Duration): Double =
    accuracyM + WALKING_M_PER_S * (now - takenAt).toDouble(DurationUnit.SECONDS).coerceAtLeast(0.0)

/** Null when the error is too big: then the photo is sent as `image_only`. */
fun PhonePosition.searchArea(now: Duration): SearchArea? {
    val error = errorM(now)
    return if (error <= MAX_ERROR_M) SearchArea(point, ARTWORK_RADIUS_M + error, error, simulated) else null
}

/** The part of the catalogue around the phone: without network the saved one can be of another place. */
fun LocalCatalog.within(area: SearchArea): LocalCatalog {
    val near = cards.filter { card -> card.location?.let { distanceM(area.center, it) <= area.radiusM } ?: false }
    val ids = near.mapTo(HashSet()) { it.artworkId }
    val nearVectors = vectors.filter { it.artworkId in ids }
    return LocalCatalog(nodeId, catalogVersion, embeddingVersion, downloadedAt, near, nearVectors, totalInRadius, isComplete)
}

/** @param from where the last catalogue was downloaded, null when nothing was downloaded since the app started. */
fun needsNewCatalog(from: PointDto?, current: PointDto): Boolean =
    from == null || distanceM(from, current) > REFRESH_DISTANCE_M

/** Distance on the surface of the Earth, haversine formula. */
fun distanceM(a: PointDto, b: PointDto): Double {
    val dLat = Math.toRadians(b.lat - a.lat)
    val dLon = Math.toRadians(b.lon - a.lon)
    val h = sin(dLat / 2).pow(2) + cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sin(dLon / 2).pow(2)
    return 2 * EARTH_RADIUS_M * asin(sqrt(h.coerceAtMost(1.0)))
}

/** Values of the architecture. */
private const val ARTWORK_RADIUS_M = 300.0
private const val MAX_ERROR_M = 100.0
private const val REFRESH_DISTANCE_M = 100.0

/** PROVISIONAL, to be corrected with outdoor tests. */
private const val WALKING_M_PER_S = 1.5
private const val EARTH_RADIUS_M = 6_371_000.0
