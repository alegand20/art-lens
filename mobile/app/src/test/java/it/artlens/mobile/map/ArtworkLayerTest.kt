package it.artlens.mobile.map

import it.artlens.mobile.catalog.ArtworkCardDto
import it.artlens.mobile.catalog.PointDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.maplibre.geojson.Point

/** What the map receives about the artworks. */
class ArtworkLayerTest {
    private val place = PointDto(lat = 41.8902, lon = 12.4922)
    private val card = ArtworkCardDto("a", "Colosseo", null, "monument", place, "verified", emptyList(), null, null, 1)

    @Test
    fun `every artwork has its place, its name and its turn`() {
        val feature = placeFeature(order = 3, MapArtwork(card, place, found = true).place, shown = false)
        val point = feature.geometry() as Point
        assertEquals(listOf(41.8902, 12.4922), listOf(point.latitude(), point.longitude()))
        assertEquals("a", feature.getStringProperty(ID))
        assertEquals("Colosseo", feature.getStringProperty(NAME))
        assertEquals(3, feature.getNumberProperty(ORDER).toInt())
    }

    @Test
    fun `a found artwork has another sign`() {
        val signs = listOf(true, false).map { placeFeature(0, MapArtwork(card, place, it).place, shown = false).getStringProperty(SIGN) }
        assertNotEquals(signs[0], signs[1])
    }

    @Test
    fun `a stop has the sign of its number, until it is seen`() {
        fun sign(found: Boolean, number: Int?) =
            placeFeature(0, MapPlace("a", "Colosseo", place, found, number), shown = false).getStringProperty(SIGN)
        assertEquals(4, listOf(sign(false, null), sign(false, 1), sign(false, 10), sign(true, 1)).distinct().size)
        assertEquals(sign(true, null), sign(true, 1))
    }

    @Test
    fun `the artwork that the user is looking at has the same sign, but bigger`() {
        val (other, shown) = listOf(false, true).map { placeFeature(0, MapArtwork(card, place, found = false).place, it) }
        assertEquals(other.getStringProperty(SIGN), shown.getStringProperty(SIGN))
        assertTrue(shown.getNumberProperty(SIZE).toFloat() > other.getNumberProperty(SIZE).toFloat())
    }

    @Test
    fun `a finger touches all the signs that it covers, the closest first`() {
        val signs = listOf("far" to (130f to 100f), "second" to (112f to 100f), "first" to (100f to 95f), "edge" to (100f to 124f))
        assertEquals(listOf("first", "second", "edge"), within(24f, 100f to 100f, signs))
        assertEquals(emptyList<String>(), within(24f, 300f to 300f, signs))
    }
}
