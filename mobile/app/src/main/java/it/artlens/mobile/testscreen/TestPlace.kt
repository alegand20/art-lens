package it.artlens.mobile.testscreen

import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.location.SearchArea

/**
 * TEST ONLY: invented positions, declared on the screen and in the log. The points are the ones of the artworks in the
 * catalogue. The radius is the real one, 300 m, plus an invented error of 10 m.
 */
enum class TestPlace(val label: String, val area: SearchArea) {
    /** One artwork nearby: there is no second one to compare. */
    PANTHEON("Pantheon", near(41.898611, 12.476944)),

    /** Two artworks, Colosseo and Arco di Costantino. */
    COLOSSEUM("Colosseo", near(41.890278, 12.492222)),

    /** Two artworks in the same place, the church and the Mosè inside it. */
    SAN_PIETRO_IN_VINCOLI("San Pietro in Vincoli", near(41.893872, 12.493069)),

    /** Four artworks. */
    SANTA_MARIA_DEGLI_ANGELI("Santa Maria degli Angeli", near(41.903056, 12.496944)),

    /** All the artworks of the mock edge, to save them before going around Rome. */
    ALL_ROME("Tutta Roma", SearchArea(PointDto(41.8967, 12.4822), radiusM = 10_000.0, errorM = 10.0, simulated = true)),
}

private fun near(lat: Double, lon: Double) = SearchArea(PointDto(lat, lon), radiusM = 310.0, errorM = 10.0, simulated = true)
