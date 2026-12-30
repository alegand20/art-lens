package it.artlens.mobile.itinerary

import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.network.contractJson
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Instant

/** The active itinerary, SYNTHETIC: the example of the contract with other stops, all on the same street. */
class VisitRepositoryTest {
    private val dao = FakeVisitDao()
    private val visits = VisitRepository(dao)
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
        visits.setReturns("alice", false, here)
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
        visits.remove("alice", "far", here)
        assertEquals(200.0, visit().lengthM!!, 1.0)
        visits.remove("alice", "near", here)
        assertEquals("one stop must be left", listOf("near"), visit().chosenIds)
        visits.restore("alice", "behind", here)
        visits.restore("alice", "behind", here)
        assertEquals(listOf("behind", "near"), visit().chosenIds.sorted())
        assertEquals(300.0, visit().lengthM!!, 1.0)
    }

    @Test
    fun `without a position there are no numbers, until the user asks for them`() = runBlocking {
        start(from = null)
        assertNull(visit().lengthM)
        assertNull(visit().numberOf(visit().stops.first()))
        assertEquals("as they arrived", listOf("far", "near", "behind"), visit().chosenIds)
        visits.reorder("alice", here)
        assertNotNull(visit().lengthM)
        val order = visit().chosenIds
        visits.remove("alice", order[1], from = null)
        assertNull("the old length is wrong", visit().lengthM)
        assertEquals("the list does not move", order - order[1], visit().chosenIds)
    }

    @Test
    fun `the order starts from where the user is now`() = runBlocking {
        start()
        visits.setReturns("alice", false, here)
        visits.reorder("alice", itinerary.stops.first().location)
        assertEquals(listOf("far", "near", "behind"), visit().chosenIds)
    }

    @Test
    fun `nothing happens without an active itinerary`() = runBlocking {
        visits.reorder("alice", here)
        visits.remove("alice", "near", here)
        assertNull(visits.observe("alice").first())
    }

    private suspend fun start(chosen: List<String> = listOf("far", "near", "behind"), from: PointDto? = here) =
        visits.start("alice", Received(itinerary, mock = true), chosen, from, now)

    private suspend fun visit() = visits.observe("alice").first()!!

    private fun stop(id: String, metersEast: Int) =
        example.stops.first().copy(stopId = id, name = id, location = PointDto(here.lat, here.lon + metersEast / 82_776.0))
}

/** The queries of [VisitDao] on a map. The real ones are tested on the emulator by VisitDatabaseTest. */
private class FakeVisitDao : VisitDao {
    private val rows = MutableStateFlow(emptyMap<String, VisitRow>())

    override fun observe(userId: String): Flow<VisitRow?> = rows.map { it[userId] }

    override suspend fun find(userId: String) = rows.value[userId]

    override suspend fun start(row: VisitRow) {
        if (row.userId !in rows.value) rows.value += row.userId to row
    }

    override suspend fun write(row: VisitRow) {
        if (row.userId in rows.value) rows.value += row.userId to row
    }
}
