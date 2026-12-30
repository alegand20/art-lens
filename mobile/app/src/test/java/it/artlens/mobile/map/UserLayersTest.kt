package it.artlens.mobile.map

import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.location.Heading
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.maplibre.geojson.Point

/** What the map receives about the user. */
class UserLayersTest {
    private val colosseum = PointDto(lat = 41.8902, lon = 12.4922)

    @Test
    fun `the position is not turned around`() {
        val point = userFeature(colosseum, heading = null).geometry() as Point
        assertEquals(41.8902, point.latitude(), 0.0)
        assertEquals(12.4922, point.longitude(), 0.0)
    }

    @Test
    fun `the cone has the direction of the camera`() =
        assertEquals(298.5, userFeature(colosseum, Heading(298.5, accuracyDeg = 10.0)).getNumberProperty(HEADING).toDouble(), 0.0)

    @Test
    fun `without a reliable direction there is no cone`() = assertFalse(userFeature(colosseum, heading = null).hasProperty(HEADING))
}
