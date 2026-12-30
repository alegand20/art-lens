package it.artlens.mobile.itinerary

import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.network.contractJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Instant

/**
 * The itinerary that the user has started. It is a copy: it works without network, and a change on the cloud does not touch
 * it.
 *
 * @property chosenIds the stops to visit, in order.
 * @property returns true to go back to the starting point at the end.
 * @property lengthM of the whole tour, in a straight line. Null when the position was not known: then the order has no
 * meaning and the stops have no number.
 * @property mock true when the itinerary was invented by a mock.
 */
data class Visit(
    val itinerary: ItineraryDto,
    val chosenIds: List<String>,
    val returns: Boolean,
    val lengthM: Double?,
    val startedAt: Instant,
    val mock: Boolean,
) {
    val stops: List<StopDto> = chosenIds.mapNotNull { id -> itinerary.stops.find { it.stopId == id } }
    val removedStops: List<StopDto> = itinerary.stops.filter { it.stopId !in chosenIds }

    /** A visit needs a stop. */
    val canRemove: Boolean get() = stops.size > 1

    /** Null when the stops have no order. */
    fun numberOf(stop: StopDto): Int? = if (lengthM == null) null else stops.indexOf(stop) + 1

    /** @param from null when the position is not known: without it there is no shortest tour. */
    internal fun orderedFrom(from: PointDto?): Visit {
        if (from == null) return copy(lengthM = null)
        val tour = shortestTour(from, stops.map { it.location }, returns)
        return copy(chosenIds = tour.order.map { stops[it].stopId }, lengthM = tour.lengthM)
    }
}

/**
 * The active itinerary of every user of this phone, one at a time. The order is computed only when the user asks for
 * something, never while they walk. The position is used and never saved.
 */
class VisitRepository(private val dao: VisitDao) {
    /** A change starts from the result of the one before. */
    private val writing = Mutex()

    /** Null when the user has not started any. */
    fun observe(userId: String): Flow<Visit?> = dao.observe(userId).map { it?.toVisit() }

    /**
     * Nothing happens when another itinerary is active.
     *
     * @param chosenIds the stops that the user wants to see. The others stay in the copy, and can be put back.
     */
    suspend fun start(userId: String, itinerary: Received<ItineraryDto>, chosenIds: List<String>, from: PointDto?, now: Instant = Instant.now()) {
        val visit = Visit(itinerary.value, chosenIds, returns = true, lengthM = null, now, itinerary.mock)
        dao.start(withContext(Dispatchers.Default) { visit.orderedFrom(from) }.toRow(userId))
    }

    suspend fun reorder(userId: String, from: PointDto) = change(userId, from) { it }

    suspend fun setReturns(userId: String, returns: Boolean, from: PointDto?) = change(userId, from) { it.copy(returns = returns) }

    suspend fun remove(userId: String, stopId: String, from: PointDto?) = change(userId, from) {
        if (it.canRemove) it.copy(chosenIds = it.chosenIds - stopId) else it
    }

    suspend fun restore(userId: String, stopId: String, from: PointDto?) = change(userId, from) {
        it.copy(chosenIds = it.chosenIds - stopId + stopId)
    }

    private suspend fun change(userId: String, from: PointDto?, change: (Visit) -> Visit) = writing.withLock {
        val old = dao.find(userId)?.toVisit() ?: return@withLock
        dao.write(withContext(Dispatchers.Default) { change(old).orderedFrom(from) }.toRow(userId))
    }
}

private fun Visit.toRow(userId: String) = VisitRow(
    userId,
    contractJson.encodeToString(itinerary),
    contractJson.encodeToString(chosenIds),
    returns,
    lengthM,
    startedAt.toEpochMilli(),
    mock,
)

private fun VisitRow.toVisit() = Visit(
    contractJson.decodeFromString(itinerary),
    contractJson.decodeFromString(chosenIds),
    returns,
    lengthM,
    Instant.ofEpochMilli(startedAtMs),
    mock,
)
