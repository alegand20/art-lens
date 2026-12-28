package it.artlens.mobile.testscreen

import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.location.distanceM
import it.artlens.mobile.network.contractJson
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The places are useful only if the mock edge has the expected number of artworks around them. */
class TestPlaceTest {

    @Test
    fun `every place has the expected artworks nearby`() {
        val points = contractJson.parseToJsonElement(File("../tools/mock_catalog.json").readText())
            .jsonObject.getValue("artworks").jsonArray
            .map { contractJson.decodeFromJsonElement<PointDto>(it.jsonObject.getValue("location")) }
        val counts = TestPlace.entries.associateWith { place ->
            points.count { distanceM(place.area.center, it) <= place.area.radiusM }
        }
        assertEquals(
            mapOf(
                TestPlace.PANTHEON to 1,
                TestPlace.COLOSSEUM to 2,
                TestPlace.SAN_PIETRO_IN_VINCOLI to 2,
                TestPlace.SANTA_MARIA_DEGLI_ANGELI to 4,
                TestPlace.ALL_ROME to 20,
            ),
            counts,
        )
        assertTrue(TestPlace.entries.all { it.area.simulated })
    }
}
