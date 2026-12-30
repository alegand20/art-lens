package it.artlens.mobile.catalog

import it.artlens.mobile.network.ApiException
import it.artlens.mobile.network.contractJson
import it.artlens.mobile.recognition.ImageEmbedder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Instant

/** Uses the SYNTHETIC example of the API contract, so a change of the contract breaks these tests. */
class CatalogRowsTest {
    private val now = Instant.parse("2026-12-27T10:00:05.123Z")
    private val fixture = File("../../contracts/fixtures/artworks.json").readText()
    private val answer = contractJson.decodeFromString<NearbyCatalogDto>(fixture)

    @Test
    fun `the example of the contract becomes a catalogue ready for the recognition`() {
        val catalog = answer.toRows(now).toLocalCatalog()
        assertEquals("rome", catalog.nodeId)
        assertEquals(12L, catalog.catalogVersion)
        assertEquals("2026-12-27T10:00:05Z", catalog.downloadedAt)
        assertTrue(catalog.isComparable)
        assertEquals(answer.artworks.map { it.artworkId }, catalog.cards.map { it.artworkId })
        assertEquals(PointDto(41.8902, 12.4922), catalog.cards.first().location)
        assertEquals("SYNTHETIC", catalog.cards.first().image?.license)
        assertEquals(listOf(1, 1), catalog.vectors.map { it.vectors.size })
        assertEquals(ImageEmbedder.DIMENSIONS, catalog.vectors.first().vectors.first().size)
    }

    @Test
    fun `vectors of another model are never compared but the cards stay`() {
        val catalog = answer.copy(embeddingVersion = "other").toRows(now).toLocalCatalog()
        assertFalse(catalog.isComparable)
        assertEquals(2, catalog.cards.size)
        assertTrue(catalog.vectors.all { it.vectors.isEmpty() })
    }

    @Test
    fun `an empty catalogue is valid`() =
        assertTrue(answer.copy(artworks = emptyList()).toRows(now).toLocalCatalog().cards.isEmpty())

    @Test
    fun `the list is complete only when the edge has no other artworks nearby`() {
        assertTrue(answer.toRows(now).toLocalCatalog().isComplete)
        val cut = answer.copy(totalInRadius = 3).toRows(now).toLocalCatalog()
        assertFalse(cut.isComplete)
        assertEquals(3, cut.totalInRadius)
    }

    @Test
    fun `one wrong vector refuses the whole answer`() {
        val artwork = answer.artworks.first()
        val broken = artwork.copy(references = artwork.references.map { it.copy(embeddingB64 = "AAAA") })
        assertThrows(ApiException.InvalidAnswer::class.java) { answer.copy(artworks = listOf(broken)).toRows(now) }
    }

    @Test
    fun `the same artwork twice refuses the whole answer`() {
        val twice = answer.artworks + answer.artworks.first()
        assertThrows(ApiException.InvalidAnswer::class.java) { answer.copy(artworks = twice).toRows(now) }
    }
}
