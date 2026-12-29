package it.artlens.mobile.testscreen

import it.artlens.mobile.catalog.ArtworkDto
import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.location.Heading
import it.artlens.mobile.location.distanceM
import it.artlens.mobile.location.towards
import it.artlens.mobile.network.contractJson
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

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
        fun first(degrees: Double) = nearby.towards(center, Heading(degrees.mod(360.0), null)).first().nearbyLabel(center)
        // Also with the error of 30 degrees measured with a phone.
        for (error in listOf(-30.0, 0.0, 30.0)) {
            assertEquals("Colosseo (24°, 107 m)", first(24 + error))
            assertEquals("Arco di Costantino (298°, 102 m)", first(298 + error))
        }
    }

    @Test
    fun `an artwork on the spot has no direction`() {
        val colosseum = artworks.single { it.name == "Colosseo" }
        assertEquals("Colosseo (qui)", colosseum.nearbyLabel(TestPlace.COLOSSEUM.area.center))
        assertEquals("Colosseo", colosseum.copy(location = null).nearbyLabel(TestPlace.COLOSSEUM.area.center))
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
