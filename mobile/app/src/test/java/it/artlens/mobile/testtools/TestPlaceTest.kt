package it.artlens.mobile.testtools

import it.artlens.mobile.catalog.ArtworkDto
import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.location.Heading
import it.artlens.mobile.location.distanceM
import it.artlens.mobile.nearby.Side
import it.artlens.mobile.nearby.around
import it.artlens.mobile.network.contractJson
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.roundToInt

/** The places are useful only if the mock edge has the expected number of artworks around them. */
class TestPlaceTest {

    @Test
    fun `every place has the expected artworks nearby`() {
        val points = artworks.map { it.location!! }
        val counts = TestPlace.entries.associateWith { place ->
            points.count { distanceM(place.area.center, it) <= place.area.radiusM }
        }
        assertEquals(
            mapOf(
                TestPlace.PANTHEON to 1,
                TestPlace.COLOSSEUM to 2,
                TestPlace.NEAR_COLOSSEUM to 2,
                TestPlace.SAN_PIETRO_IN_VINCOLI to 2,
                TestPlace.SANTA_MARIA_DEGLI_ANGELI to 4,
                TestPlace.ALL_ROME to 20,
            ),
            counts,
        )
        assertTrue(TestPlace.entries.all { it.area.simulated })
    }

    @Test
    fun `turning around, the artwork in front of the camera comes first`() {
        val center = TestPlace.NEAR_COLOSSEUM.area.center
        val nearby = artworks.filter { distanceM(center, it.location!!) <= TestPlace.NEAR_COLOSSEUM.area.radiusM }
        fun first(degrees: Double) = nearby.around(center, Heading(degrees.mod(360.0), null)).first()
        // Also with the error of 30 degrees measured with a phone.
        for (error in listOf(-30.0, 0.0, 30.0)) {
            for ((name, bearing, distance) in listOf(Triple("Colosseo", 24, 107), Triple("Arco di Costantino", 298, 102))) {
                val found = first(bearing + error)
                assertEquals(name, found.card.name)
                assertEquals(bearing to distance, found.bearingDeg!!.roundToInt() to found.distanceM.roundToInt())
                assertEquals(Side.FRONT, found.side)
            }
        }
    }

    @Test
    fun `an artwork on the spot has no direction`() {
        val found = artworks.filter { it.name == "Colosseo" }.around(TestPlace.COLOSSEUM.area.center, Heading(0.0, null)).single()
        assertNull(found.bearingDeg)
        assertNull(found.side)
    }

    private val artworks: List<ArtworkDto> = contractJson.parseToJsonElement(File("../tools/mock_catalog.json").readText())
        .jsonObject.getValue("artworks").jsonArray
        .map { it.jsonObject }
        .map { artwork ->
            ArtworkDto(
                artwork.getValue("artwork_id").jsonPrimitive.content, artwork.getValue("name").jsonPrimitive.content, null, "monument",
                contractJson.decodeFromJsonElement<PointDto>(artwork.getValue("location")), "verified", emptyList(), null, null, 1, emptyList(),
            )
        }
}
