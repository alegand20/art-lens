package it.artlens.mobile.location

import it.artlens.mobile.catalog.ArtworkDto
import it.artlens.mobile.catalog.LocalCatalog
import it.artlens.mobile.catalog.NearbyCatalogDto
import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.catalog.contractJson
import it.artlens.mobile.recognition.ArtworkVectors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class SearchAreaTest {
    private val here = PointDto(lat = 41.8902, lon = 12.4922)

    @Test
    fun `distances match known values`() {
        assertEquals(0.0, distanceM(here, here), 0.0)
        // One degree of latitude on a sphere of 6371 km.
        assertEquals(111_195.0, distanceM(PointDto(41.0, 12.0), PointDto(42.0, 12.0)), 1.0)
        // One degree of longitude is shorter by the cosine of the latitude.
        assertEquals(55_597.0, distanceM(PointDto(60.0, 12.0), PointDto(60.0, 13.0)), 5.0)
        assertEquals(222_390.0, distanceM(PointDto(0.0, 179.0), PointDto(0.0, -179.0)), 1.0)
    }

    @Test
    fun `the radius grows with the error up to 100 metres more`() {
        assertEquals(312.0, position(accuracy = 12.0).searchArea(now = 0.seconds)!!.radiusM, 0.01)
        assertEquals(400.0, position(accuracy = 100.0).searchArea(now = 0.seconds)!!.radiusM, 0.01)
        assertNull(position(accuracy = 100.1).searchArea(now = 0.seconds))
        assertNull(position(accuracy = Double.POSITIVE_INFINITY).searchArea(now = 0.seconds))
    }

    @Test
    fun `an old position gets worse until it cannot be used`() {
        assertEquals(55.0, position(accuracy = 10.0).errorM(now = 30.seconds), 0.01)
        assertEquals(355.0, position(accuracy = 10.0).searchArea(now = 30.seconds)!!.radiusM, 0.01)
        assertNull(position(accuracy = 10.0).searchArea(now = 2.minutes))
        assertEquals("never better than measured", 10.0, position(10.0, takenAt = 5.seconds).errorM(now = 0.seconds), 0.0)
    }

    @Test
    fun `only the artworks around the phone are candidates`() {
        val catalog = catalog("near" to north(299.0), "far" to north(301.0), "unknown" to null)
        val nearby = catalog.within(SearchArea(here, 300.0, errorM = 0.0, simulated = false))
        assertEquals(listOf("near"), nearby.cards.map { it.artworkId })
        assertEquals(listOf("near"), nearby.vectors.map { it.artworkId })
        assertEquals("the saved catalogue does not change", 3, catalog.cards.size)
        assertTrue("far artworks do not make the list incomplete", nearby.isComplete)
        assertFalse(catalog("near" to here, total = 2).within(SearchArea(here, 300.0, 0.0, simulated = false)).isComplete)
    }

    @Test
    fun `a catalogue of another city has no candidates`() {
        val milan = SearchArea(PointDto(45.4642, 9.19), 300.0, errorM = 0.0, simulated = false)
        assertTrue(catalog("near" to here).within(milan).cards.isEmpty())
    }

    @Test
    fun `a new catalogue is needed at the start and after 100 metres`() {
        assertTrue(needsNewCatalog(from = null, here))
        assertFalse(needsNewCatalog(here, north(99.0)))
        assertTrue(needsNewCatalog(here, north(101.0)))
    }

    private fun position(accuracy: Double, takenAt: Duration = 0.seconds) =
        PhonePosition(here, accuracy, takenAt, simulated = false)

    private fun north(metres: Double) = PointDto(here.lat + metres / 111_195.0, here.lon)

    /** SYNTHETIC cards, copied from the example of the contract. */
    private fun catalog(vararg artworks: Pair<String, PointDto?>, total: Int = artworks.size): LocalCatalog {
        val fixture = File("../../contracts/fixtures/artworks.json").readText()
        val card: ArtworkDto = contractJson.decodeFromString<NearbyCatalogDto>(fixture).artworks.first()
        return LocalCatalog(
            "synthetic", 1, "synthetic", "2026-12-28T10:00:00Z",
            artworks.map { (id, point) -> card.copy(artworkId = id, location = point) },
            artworks.map { (id, _) -> ArtworkVectors(id, emptyList()) },
            totalInRadius = total,
        )
    }
}
