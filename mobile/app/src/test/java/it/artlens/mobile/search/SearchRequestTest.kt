package it.artlens.mobile.search

import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.location.Heading
import it.artlens.mobile.location.SearchArea
import it.artlens.mobile.network.contractJson
import it.artlens.mobile.recognition.CaptureMode
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import java.io.File
import java.time.Instant

class SearchRequestTest {
    private val area = SearchArea(PointDto(41.8902, 12.4922), radiusM = 312.0, errorM = 12.0, simulated = false)
    private val request = SearchRequest(Instant.parse("2026-12-27T10:00:00.123Z"), area, listOf("wd:Q10285", "wd:Q99309"))
    private val colosseum = ArtworkName("wd:Q10285", "Colosseo")

    @Test
    fun `the metadata have the fields and the format of the contract example`() {
        val example = contractJson.parseToJsonElement(
            File("../../contracts/fixtures/recognize_metadata_on_site.json").readText(),
        ).jsonObject
        val sent = contractJson.parseToJsonElement(contractJson.encodeToString(request.toMetadata())).jsonObject
        assertEquals(example.keys, sent.keys)
        listOf("captured_at", "mode", "location", "ocr_text").forEach { assertEquals(it, example[it], sent[it]) }
        assertEquals("\"en\"", sent["language"].toString())
    }

    @Test
    fun `without a usable position it is image_only and null is written`() {
        val sent = contractJson.parseToJsonElement(contractJson.encodeToString(request.copy(area = null).toMetadata())).jsonObject
        assertEquals("\"image_only\"", sent["mode"].toString())
        assertEquals(JsonNull, sent["location"])
    }

    @Test
    fun `the direction is sent with the position and never for a picture`() {
        val pointed = request.copy(heading = Heading(120.0, 15.5))
        assertEquals(120.0, pointed.toMetadata().headingDeg)
        assertEquals(15.5, pointed.toMetadata().headingAccuracyDeg)
        assertEquals(120.0, pointed.without(colosseum).toMetadata().headingDeg)
        assertEquals(null, pointed.asPicture().toMetadata().headingDeg)
        assertEquals(null, pointed.asPicture().toMetadata().headingAccuracyDeg)
        assertEquals(null, request.toMetadata().headingDeg)
    }

    @Test
    fun `a refused artwork is excluded in a new request`() {
        val next = request.without(colosseum)
        assertNotEquals(request.requestId, next.requestId)
        assertEquals(listOf("wd:Q10285"), next.toMetadata().excludedIds)
        assertEquals(listOf("wd:Q99309"), next.toMetadata().candidateIds)
        val last = next.without(ArtworkName("wd:Q99309", "Pantheon")).without(colosseum)
        assertEquals(listOf("wd:Q10285", "wd:Q99309"), last.toMetadata().excludedIds)
        assertEquals(request.toMetadata().capturedAt, last.toMetadata().capturedAt)
    }

    @Test
    fun `a photo of a picture loses the position but not the refused artworks`() {
        val picture = request.without(colosseum).asPicture()
        assertEquals(CaptureMode.IMAGE_ONLY, picture.mode)
        assertNotEquals(request.requestId, picture.requestId)
        with(picture.toMetadata()) {
            assertEquals(null, location)
            assertEquals(emptyList<String>(), candidateIds)
            assertEquals(listOf("wd:Q10285"), excludedIds)
        }
    }

    @Test
    fun `only the best candidates are suggested`() {
        val many = request.copy(candidateIds = (1..20).map { "wd:Q$it" })
        assertEquals(listOf("wd:Q1", "wd:Q2", "wd:Q3", "wd:Q4", "wd:Q5"), many.toMetadata().candidateIds)
    }
}
