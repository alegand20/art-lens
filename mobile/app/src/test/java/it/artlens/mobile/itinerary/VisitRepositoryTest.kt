package it.artlens.mobile.itinerary

import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.history.FakeHistoryDao
import it.artlens.mobile.history.HistoryEntryDto
import it.artlens.mobile.history.HistoryNote
import it.artlens.mobile.history.HistoryRepository
import it.artlens.mobile.history.HistoryRow
import it.artlens.mobile.history.HistoryState
import it.artlens.mobile.history.markedByHand
import it.artlens.mobile.history.toRequestJson
import it.artlens.mobile.location.SearchArea
import it.artlens.mobile.network.contractJson
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Instant

/** The active itinerary, SYNTHETIC: the example of the contract with other stops, all on the same street. */
class VisitRepositoryTest {
    private val dao = FakeVisitDao()
    private val savedHistory = FakeHistoryDao()
    private val history = HistoryRepository(savedHistory) { error("No cloud here") }
    private val visits = VisitRepository(dao, history)
    private val here = PointDto(lat = 41.8900, lon = 12.4920)
    private val example = contractJson.decodeFromString<ItineraryDto>(File("../../contracts/fixtures/itinerary.json").readText())
    private val itinerary = example.copy(stops = listOf(stop("far", 300), stop("near", 100), stop("behind", -50)))
    private val now = Instant.ofEpochMilli(1_000)

    @Test
    fun `starting saves a whole copy with its order`() = runBlocking {
        start()
        val visit = visit()
        assertEquals(itinerary, visit.itinerary)
        assertEquals(now, visit.startedAt)
        assertTrue("invented data stay declared", visit.mock)
        assertTrue("the return is the rule", visit.returns)
        assertEquals(700.0, visit.lengthM!!, 1.0)
        assertEquals(listOf(1, 2, 3), visit.stops.map(visit::numberOf))
    }

    @Test
    fun `without the return the tour ends far away`() = runBlocking {
        start()
        visits.setReturns("alice", false, at(here))
        assertEquals(listOf("behind", "near", "far"), visit().chosenIds)
        assertEquals(400.0, visit().lengthM!!, 1.0)
        assertFalse(visit().returns)
    }

    @Test
    fun `only one itinerary at a time, for each user`() = runBlocking {
        start()
        visits.start("alice", Received(itinerary.copy(title = "Another"), mock = false), listOf("near"), here)
        assertEquals("the first one stays", itinerary.title, visit().itinerary.title)
        assertNull(visits.observe("bob").first())
        visits.start("bob", Received(itinerary, mock = false), listOf("near"), here)
        assertEquals(1, visits.observe("bob").first()!!.stops.size)
        assertEquals(3, visit().stops.size)
    }

    @Test
    fun `stops removed before or after the start can be put back`() = runBlocking {
        start(chosen = listOf("far", "near"))
        assertEquals(listOf("behind"), visit().removedStops.map { it.stopId })
        visits.remove("alice", "far", at(here))
        assertEquals(200.0, visit().lengthM!!, 1.0)
        visits.remove("alice", "near", at(here))
        assertEquals("one stop must be left", listOf("near"), visit().chosenIds)
        visits.restore("alice", "behind", at(here))
        visits.restore("alice", "behind", at(here))
        assertEquals(listOf("behind", "near"), visit().chosenIds.sorted())
        assertEquals(300.0, visit().lengthM!!, 1.0)
    }

    @Test
    fun `without a position there are no numbers, until the user asks for them`() = runBlocking {
        start(from = null)
        assertNull(visit().lengthM)
        assertNull(visit().numberOf(visit().stops.first()))
        assertEquals("as they arrived", listOf("far", "near", "behind"), visit().chosenIds)
        visits.reorder("alice", at(here))
        assertNotNull(visit().lengthM)
        val order = visit().chosenIds
        visits.remove("alice", order[1], at(null))
        assertNull("the old length is wrong", visit().lengthM)
        assertEquals("the list does not move", order - order[1], visit().chosenIds)
    }

    @Test
    fun `the order starts from where the user is now`() = runBlocking {
        start()
        visits.setReturns("alice", false, at(here))
        visits.reorder("alice", at(itinerary.stops.first().location))
        assertEquals(listOf("far", "near", "behind"), visit().chosenIds)
    }

    @Test
    fun `nothing happens without an active itinerary`() = runBlocking {
        visits.reorder("alice", at(here))
        visits.remove("alice", "near", at(here))
        assertNull(visits.observe("alice").first())
    }

    @Test
    fun `an artwork is marked by hand, and a second touch removes the mark`() = runBlocking {
        start()
        visits.mark("alice", "near", at(here), now)
        val first = visit().marks.single()
        visits.mark("alice", "near", at(here), now.plusSeconds(60))
        assertEquals("the first time stays", first, visit().marks.single())
        assertEquals(1 to 3, visit().seenIds.size to visit().artworkCount)
        assertTrue(visit().isSeen(stopOf("near")))
        assertEquals("the others keep their numbers", listOf(1, 2, 3), visit().stops.map(visit()::numberOf))
        visits.unmark("alice", "near")
        assertEquals(emptySet<String>(), visit().seenIds)
        visits.mark("alice", "near", at(here), now)
        assertNotEquals("another entry", first.requestId, visit().marks.single().requestId)
        visits.mark("alice", "not here", at(here))
        assertEquals("only the artworks of the itinerary", 1, visit().marks.size)
    }

    @Test
    fun `marked on the spot only within 300 m and the error of the position`() = runBlocking {
        val cases = mapOf(
            "close" to at(here, errorM = 5.0),
            "the error reaches it" to at(here, errorM = 60.0),
            "no position" to at(null),
            "fake position" to at(here, errorM = 60.0, simulated = true),
        )
        val onSite = cases.mapValues { (_, moment) ->
            visits.abandon("alice")
            // It is 350 m away.
            start(itinerary.copy(stops = listOf(stop("far", 350))), listOf("far"))
            visits.mark("alice", "far", moment)
            visit().marks.single().let { it.onSite to it.simulatedPosition }
        }
        val expected = listOf(false to false, true to false, false to false, false to true)
        assertEquals(cases.keys.zip(expected).toMap(), onSite)
    }

    @Test
    fun `the tour is only about the stops still to see`() = runBlocking {
        start()
        visits.setReturns("alice", false, at(here))
        visits.mark("alice", "near", at(here))
        visits.reorder("alice", at(here, photos = setOf("behind")))
        assertEquals("seen by hand or with a photo", listOf("behind", "near", "far"), visit().chosenIds)
        assertEquals(300.0, visit().lengthM!!, 1.0)
        visits.mark("alice", "far", at(here))
        val before = visit()
        visits.reorder("alice", at(null, photos = setOf("behind")))
        assertEquals("nothing left to see, nothing to compute", before, visit())
    }

    @Test
    fun `a museum is seen when all its artworks are`() = runBlocking {
        val museum = stop("museum", 100).copy(artworks = listOf(card("a"), card("b")))
        start(itinerary.copy(stops = listOf(museum, stop("near", 50))), listOf("museum", "near"))
        visits.mark("alice", "a", at(here))
        assertFalse(visit().isSeen(museum))
        assertEquals(1, visit().seenIn(museum))
        assertTrue(visit().copy(photoIds = setOf("b")).isSeen(museum))
        visits.remove("alice", "museum", at(here))
        assertEquals("what was seen in a removed stop still counts", 1 to 2, visit().seenIds.size to visit().artworkCount)
    }

    @Test
    fun `the end saves the artworks marked by hand, once`() = runBlocking {
        start()
        visits.mark("alice", "near", at(here), Instant.parse("2026-12-30T10:20:05.700Z"))
        visits.mark("alice", "far", at(null), Instant.parse("2026-12-30T10:30:00Z"))
        visits.mark("alice", "behind", at(here))
        val closed = dao.find("alice")!!
        visits.conclude("alice", photoIds = setOf("behind"))
        assertNull(visits.observe("alice").first())
        val saved = history.observe("alice").first()
        assertEquals("the photo has its own entry", listOf("far" to "image_only", "near" to "on_site"), saved.map { it.entry.artwork.artworkId to it.entry.mode })
        assertTrue("invented data stay declared", saved.all { it.mock && it.state == HistoryState.TO_SEND && it.entry.markedByHand })
        // As if the app had been closed before deleting the itinerary.
        dao.put(closed)
        visits.conclude("alice", photoIds = setOf("behind"))
        assertEquals(2, history.observe("alice").first().size)
        start(itinerary, listOf("near"))
        assertEquals("the next one starts without marks", emptyList<MarkRow>(), visit().marks)
    }

    @Test
    fun `the entry is the example of the contract`() = runBlocking {
        val example = File("../../contracts/fixtures/history_entry_itinerary.json").readText()
        val entry = contractJson.decodeFromString<HistoryEntryDto>(example)
        val place = stop("place", 100).copy(artworks = listOf(entry.artwork))
        start(itinerary.copy(itineraryId = entry.itineraryId!!, stops = listOf(place)), listOf("place"))
        visits.mark("alice", entry.artwork.artworkId, at(entry.artwork.location), Instant.parse(entry.recognizedAt))
        visits.conclude("alice", emptySet())
        val saved = history.observe("alice").first().single().entry.toRequestJson()
        assertEquals(Json.parseToJsonElement(example), Json.parseToJsonElement(saved))
    }

    @Test
    fun `an abandoned itinerary leaves nothing in the history`() = runBlocking {
        start()
        visits.mark("alice", "near", at(here))
        visits.abandon("alice")
        assertNull(visits.observe("alice").first())
        assertEquals(emptyList<HistoryRow>(), savedHistory.rows.value)
    }

    @Test
    fun `only the photos of this visit count`() = runBlocking {
        start()
        suspend fun photo(id: String, time: Instant, area: SearchArea? = at(here).area, confirmed: Boolean = true) =
            history.save("alice", HistoryNote("photo-$id-$time", card(id), confirmed, "edge", area, mock = false), time)
        suspend fun seen(fakePosition: Boolean = false) = visit().photographed(history.observe("alice").first(), fakePosition, mockData = false)
        photo("near", now.minusSeconds(86_400))
        photo("not here", now.plusSeconds(1))
        photo("far", now.plusSeconds(2), confirmed = false)
        photo("behind", now.plusSeconds(3), area = null)
        assertEquals("an old one, another artwork, a maybe, the picture of a book", emptySet<String>(), seen())
        photo("near", now.plusSeconds(4))
        photo("far", now.plusSeconds(5), area = at(here, simulated = true).area)
        assertEquals(setOf("near"), seen())
        assertEquals("while the fake position is on", setOf("near", "far"), seen(fakePosition = true))
        history.remove("alice", "photo-near-${now.plusSeconds(4)}")
        assertEquals("not this artwork, or removed from the history", emptySet<String>(), seen())
    }

    private fun at(point: PointDto?, errorM: Double = 10.0, simulated: Boolean = false, photos: Set<String> = emptySet()) =
        VisitMoment(point?.let { SearchArea(it, radiusM = 300 + errorM, errorM, simulated) }, photos)

    private suspend fun start(chosen: List<String> = listOf("far", "near", "behind"), from: PointDto? = here) =
        visits.start("alice", Received(itinerary, mock = true), chosen, from, now)

    private suspend fun start(other: ItineraryDto, chosen: List<String>) = visits.start("alice", Received(other, mock = true), chosen, here, now)

    private suspend fun stopOf(id: String) = visit().stops.first { it.stopId == id }

    private suspend fun visit() = visits.observe("alice").first()!!

    /** One artwork, with the same name and place. */
    private fun stop(id: String, metersEast: Int): StopDto {
        val place = PointDto(here.lat, here.lon + metersEast / 82_776.0)
        return StopDto(id, id, place, listOf(card(id).copy(location = place)))
    }

    private fun card(id: String) = example.stops.first().artworks.first().copy(artworkId = id, name = id)
}

/** The queries of [VisitDao] on a map. The real ones are tested on the emulator by VisitDatabaseTest. */
private class FakeVisitDao : VisitDao {
    private val rows = MutableStateFlow(emptyMap<String, VisitWithMarks>())

    fun put(row: VisitWithMarks) {
        rows.value += row.visit.userId to row
    }

    private fun change(userId: String, change: (VisitWithMarks) -> VisitWithMarks) {
        rows.value[userId]?.let { put(change(it)) }
    }

    override fun observe(userId: String): Flow<VisitWithMarks?> = rows.map { it[userId] }

    override suspend fun find(userId: String) = rows.value[userId]

    override suspend fun start(row: VisitRow) {
        if (row.userId !in rows.value) put(VisitWithMarks(row, emptyList()))
    }

    override suspend fun write(row: VisitRow) = change(row.userId) { it.copy(visit = row) }

    override suspend fun mark(row: MarkRow) = change(row.userId) { old ->
        if (old.marks.any { it.artworkId == row.artworkId }) old else old.copy(marks = old.marks + row)
    }

    override suspend fun unmark(userId: String, artworkId: String) =
        change(userId) { old -> old.copy(marks = old.marks.filter { it.artworkId != artworkId }) }

    override suspend fun deleteVisit(userId: String) {
        rows.value -= userId
    }

    override suspend fun deleteMarks(userId: String) = change(userId) { it.copy(marks = emptyList()) }
}
