package it.artlens.mobile.nearby

import it.artlens.mobile.catalog.ArtworkDto
import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.location.Heading
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class NearbyArtworksTest {
    private val center = PointDto(41.89, 12.49)

    @Test
    fun `the side depends on where the camera points`() {
        fun sides(heading: Double) = listOf(0.0, 90.0, 180.0, 270.0).map { sideOf(it, Heading(heading, null)) }
        assertEquals(listOf(Side.FRONT, Side.RIGHT, Side.BEHIND, Side.LEFT), sides(0.0))
        assertEquals(listOf(Side.LEFT, Side.FRONT, Side.RIGHT, Side.BEHIND), sides(90.0))
        assertEquals("across the north", Side.FRONT, sideOf(10.0, Heading(350.0, null)))
        assertEquals("across the north", Side.LEFT, sideOf(300.0, Heading(20.0, null)))
    }

    @Test
    fun `without a direction only the distance is left`() {
        val found = listOf(artwork(PointDto(center.lat + 0.001, center.lon))).around(center, heading = null).single()
        assertNull(found.side)
        assertEquals(0.0, found.bearingDeg!!, 0.1)
        assertEquals(111.0, found.distanceM, 1.0)
    }

    @Test
    fun `an artwork without a position is not nearby`() = assertTrue(listOf(artwork(null)).around(center, Heading(0.0, null)).isEmpty())

    @Test
    fun `metres, then kilometres in the language of the app`() {
        assertEquals("107 m", distanceText(106.7, Locale.ITALIAN))
        assertEquals("999 m", distanceText(999.4, Locale.ITALIAN))
        assertEquals("1,0 km", distanceText(999.6, Locale.ITALIAN))
        assertEquals("2.4 km", distanceText(2_350.1, Locale.ENGLISH))
    }

    private fun artwork(location: PointDto?) =
        ArtworkDto("a", "A", null, "monument", location, "verified", emptyList(), null, null, 1, emptyList())
}
