package it.artlens.mobile.testscreen

import it.artlens.mobile.catalog.ArtworkDto
import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.location.SearchArea
import it.artlens.mobile.location.bearingDeg
import it.artlens.mobile.location.distanceM
import kotlin.math.roundToInt

/**
 * TEST ONLY: invented positions, declared on the screen and in the log. The points are the ones of the artworks in the
 * catalogue, except [NEAR_COLOSSEUM]. The radius is the real one, 300 m, plus an invented error of 10 m.
 */
enum class TestPlace(val label: String, val area: SearchArea) {
    /** One artwork nearby: there is no second one to compare. */
    PANTHEON("Pantheon", near(41.898611, 12.476944)),

    /** Two artworks, Colosseo and Arco di Costantino. */
    COLOSSEUM("Colosseo", near(41.890278, 12.492222)),

    /**
     * Two artworks at the same distance and in different directions, to try the compass: Colosseo at 24 degrees and Arco di
     * Costantino at 298 degrees, both about 105 m away. From the other places an artwork has no direction, the user is on it.
     */
    NEAR_COLOSSEUM("Tra Colosseo e Arco", near(41.8894, 12.4917)),

    /** Two artworks in the same place, the church and the Mosè inside it. */
    SAN_PIETRO_IN_VINCOLI("San Pietro in Vincoli", near(41.893872, 12.493069)),

    /** Four artworks. */
    SANTA_MARIA_DEGLI_ANGELI("Santa Maria degli Angeli", near(41.903056, 12.496944)),

    /** All the artworks of the mock edge, to save them before going around Rome. */
    ALL_ROME("Tutta Roma", SearchArea(PointDto(41.8967, 12.4822), radiusM = 10_000.0, errorM = 10.0, simulated = true)),
}

private fun near(lat: Double, lon: Double) = SearchArea(PointDto(lat, lon), radiusM = 310.0, errorM = 10.0, simulated = true)

/** Such as "Colosseo (24°, 107 m)". On the spot there is no direction. */
internal fun ArtworkDto.nearbyLabel(center: PointDto): String {
    val point = location ?: return name
    val distance = distanceM(center, point)
    return if (distance < ON_THE_SPOT_M) "$name (qui)" else "$name (${bearingDeg(center, point).roundToInt() % 360}°, ${distance.roundToInt()} m)"
}

private const val ON_THE_SPOT_M = 10.0
