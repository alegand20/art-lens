package it.artlens.mobile.testtools

import androidx.annotation.StringRes
import it.artlens.mobile.R
import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.location.SearchArea

/**
 * TEST ONLY: invented positions, declared on the screen and in the log. The points are the ones of the artworks in the
 * catalogue, except [NEAR_COLOSSEUM]. The radius is the real one, 300 m, plus an invented error of 10 m.
 */
enum class TestPlace(@param:StringRes val label: Int, val area: SearchArea) {
    /** One artwork nearby: there is no second one to compare. */
    PANTHEON(R.string.place_pantheon, near(41.898611, 12.476944)),

    /** Two artworks, Colosseo and Arco di Costantino. */
    COLOSSEUM(R.string.place_colosseum, near(41.890278, 12.492222)),

    /**
     * Two artworks at the same distance and in different directions, to try the compass: Colosseo at 24 degrees and Arco di
     * Costantino at 298 degrees, both about 105 m away. From the other places an artwork has no direction, the user is on it.
     */
    NEAR_COLOSSEUM(R.string.place_near_colosseum, near(41.8894, 12.4917)),

    /** Two artworks in the same place, the church and the Mosè inside it. */
    SAN_PIETRO_IN_VINCOLI(R.string.place_san_pietro, near(41.893872, 12.493069)),

    /** Four artworks. */
    SANTA_MARIA_DEGLI_ANGELI(R.string.place_santa_maria, near(41.903056, 12.496944)),

    /** All the artworks of the mock edge, to save them before going around Rome. */
    ALL_ROME(R.string.place_all_rome, SearchArea(PointDto(41.8967, 12.4822), radiusM = 10_000.0, errorM = 10.0, simulated = true)),
}

private fun near(lat: Double, lon: Double) = SearchArea(PointDto(lat, lon), radiusM = 310.0, errorM = 10.0, simulated = true)
