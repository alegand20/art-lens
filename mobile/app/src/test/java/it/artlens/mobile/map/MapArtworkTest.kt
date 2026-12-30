package it.artlens.mobile.map

import it.artlens.mobile.catalog.ArtworkDto
import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.history.HistoryEntryDto
import it.artlens.mobile.history.HistoryItem
import it.artlens.mobile.history.HistoryState
import it.artlens.mobile.network.contractJson
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.time.Instant

/** Which artworks are on the map, and which ones the user has found. */
class MapArtworkTest {
    private val example = contractJson.decodeFromString<HistoryEntryDto>(File("../../contracts/fixtures/history_entry.json").readText())
    private val live = example.copy(mode = "on_site", status = "recognized")

    @Test
    fun `only what was recognized in front of the user is found`() {
        assertEquals(listOf("a"), found(item("a")))
        assertEquals("a book", emptyList<String>(), found(item("a", live.copy(mode = "image_only"))))
        assertEquals("maybe", emptyList<String>(), found(item("a", live.copy(status = "uncertain"))))
        assertEquals("a status of a future version", emptyList<String>(), found(item("a", live.copy(status = "guessed"))))
    }

    @Test
    fun `a photo with the fake position counts only while it is on`() {
        val fake = item("a", live.copy(mode = "image_only"), simulatedPosition = true)
        assertEquals(emptyList<String>(), found(fake))
        assertEquals(listOf("a"), found(fake, fakePosition = true))
        assertEquals("a book stays a book", emptyList<String>(), found(item("b", live.copy(mode = "image_only")), fakePosition = true))
        val maybe = item("a", live.copy(mode = "image_only", status = "uncertain"), simulatedPosition = true)
        assertEquals("maybe stays maybe", emptyList<String>(), found(maybe, fakePosition = true))
    }

    @Test
    fun `an artwork marked by hand counts only when the user was there`() {
        val marked = contractJson.decodeFromString<HistoryEntryDto>(File("../../contracts/fixtures/history_entry_itinerary.json").readText())
        assertEquals(listOf("a"), found(item("a", marked)))
        assertEquals(emptyList<String>(), found(item("a", marked.copy(mode = "image_only"))))
    }

    @Test
    fun `an invented entry counts only among invented data`() {
        val invented = item("a", mock = true)
        assertEquals(emptyList<String>(), found(invented))
        assertEquals(listOf("a"), found(invented, mockData = true))
    }

    @Test
    fun `an artwork seen twice is one`() = assertEquals(listOf("a", "b"), found(item("a"), item("b"), item("a")))

    @Test
    fun `the map has the known artworks and the found ones that are far`() {
        val found = listOf(item("b"), item("far")).foundArtworks(fakePosition = false, mockData = false)
        val shown = mapArtworks(listOf(known("a"), known("b"), known("b")), found)
        assertEquals(listOf("a" to false, "b" to true, "far" to true), shown.map { it.card.artworkId to it.found })
    }

    @Test
    fun `the artwork to show is the first, also when nobody else knows it`() {
        val fromHistory = item("old").entry.artwork
        val shown = mapArtworks(listOf(known("a"), known("b")), found = emptyList(), shown = fromHistory)
        val expected = listOf("old" to false, "a" to false, "b" to false)
        assertEquals("looking at it does not find it", expected, shown.map { it.card.artworkId to it.found })
        val b = known("b")
        val again = mapArtworks(listOf(known("a"), b), found = listOf(fromHistory.copy(artworkId = "b")), shown = b.toCard())
        assertEquals("only once", listOf("b" to true, "a" to false), again.map { it.card.artworkId to it.found })
    }

    @Test
    fun `an artwork without a position is not on the map`() {
        val nowhere = item("b").let { it.copy(entry = it.entry.copy(artwork = it.entry.artwork.copy(location = null))) }
        val found = listOf(nowhere).foundArtworks(fakePosition = false, mockData = false)
        assertEquals(emptyList<MapArtwork>(), mapArtworks(listOf(known("a", location = null)), found))
        assertEquals("the edge knows where it is", listOf(true), mapArtworks(listOf(known("b")), found).map { it.found })
    }

    private fun found(vararg items: HistoryItem, fakePosition: Boolean = false, mockData: Boolean = false) =
        items.toList().foundArtworks(fakePosition, mockData).map { it.artworkId }

    private fun item(id: String, entry: HistoryEntryDto = live, mock: Boolean = false, simulatedPosition: Boolean = false) = HistoryItem(
        requestId = "$id-photo",
        Instant.EPOCH,
        entry.copy(artwork = entry.artwork.copy(artworkId = id, location = PointDto(41.9, 12.5))),
        mock,
        simulatedPosition,
        HistoryState.SENT,
    )

    private fun known(id: String, location: PointDto? = PointDto(41.89, 12.49)) =
        ArtworkDto(id, id, null, "monument", location, "verified", emptyList(), null, null, 1, emptyList())
}
