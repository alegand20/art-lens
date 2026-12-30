package it.artlens.mobile.itinerary

import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.history.HistoryItem
import it.artlens.mobile.history.HistoryRepository
import it.artlens.mobile.history.MarkedArtwork
import it.artlens.mobile.history.markedByHand
import it.artlens.mobile.location.SearchArea
import it.artlens.mobile.location.distanceM
import it.artlens.mobile.map.foundArtworks
import it.artlens.mobile.network.contractJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * The itinerary that the user has started. It is a copy: it works without network, and a change on the cloud does not touch
 * it.
 *
 * @property chosenIds the stops to visit, in order.
 * @property returns true to go back to the starting point at the end.
 * @property lengthM of the whole tour, in a straight line. Null when the position was not known: then the order has no
 * meaning and the stops have no number.
 * @property mock true when the itinerary was invented by a mock.
 * @property marks artworks marked by hand.
 * @property photoIds artworks recognized with a photo during this visit, see [photographed]. They are not saved here, so an
 * entry removed from the history also takes its mark away.
 */
data class Visit(
    val itinerary: ItineraryDto,
    val chosenIds: List<String>,
    val returns: Boolean,
    val lengthM: Double?,
    val startedAt: Instant,
    val mock: Boolean,
    val marks: List<MarkRow> = emptyList(),
    val photoIds: Set<String> = emptySet(),
) {
    val stops: List<StopDto> = chosenIds.mapNotNull { id -> itinerary.stops.find { it.stopId == id } }
    val removedStops: List<StopDto> = itinerary.stops.filter { it.stopId !in chosenIds }

    /** By hand or with a photo. */
    val seenIds: Set<String> = marks.mapTo(HashSet(photoIds)) { it.artworkId }

    /** The ones of the chosen stops, and the ones already seen when their stop was removed: they are not lost. */
    val artworkCount: Int = (seenIds + stops.flatMap { it.artworkIds }).size

    val allSeen: Boolean get() = stops.all(::isSeen)

    /** A visit needs a stop. */
    val canRemove: Boolean get() = stops.size > 1

    /** Null when the stops have no order. */
    fun numberOf(stop: StopDto): Int? = if (lengthM == null) null else stops.indexOf(stop) + 1

    fun seenIn(stop: StopDto): Int = stop.artworkIds.count { it in seenIds }

    /** A museum is seen when all its artworks are. */
    fun isSeen(stop: StopDto): Boolean = seenIds.containsAll(stop.artworkIds)

    /**
     * The stops already seen go first and are not part of the tour.
     *
     * @param from null when the position is not known: without it there is no shortest tour.
     */
    internal fun orderedFrom(from: PointDto?): Visit {
        val (seen, toSee) = stops.partition(::isSeen)
        if (toSee.isEmpty()) return this
        if (from == null) return copy(lengthM = null)
        val tour = shortestTour(from, toSee.map { it.location }, returns)
        return copy(chosenIds = (seen + tour.order.map { toSee[it] }).map { it.stopId }, lengthM = tour.lengthM)
    }

    /** What the history does not have yet: an artwork that is also in a photo has its entry. */
    internal fun toSave(): List<MarkedArtwork> {
        val cards = itinerary.stops.flatMap { it.artworks }.associateBy { it.artworkId }
        return marks.filter { it.artworkId !in photoIds }.mapNotNull { mark ->
            val card = cards[mark.artworkId] ?: return@mapNotNull null
            val time = Instant.ofEpochMilli(mark.markedAtMs)
            MarkedArtwork(mark.requestId, itinerary.itineraryId, card, time, mark.onSite, mark.simulatedPosition, mock)
        }
    }
}

private val StopDto.artworkIds: List<String> get() = artworks.map { it.artworkId }

/**
 * Artworks of this itinerary that a photo recognized after the start. An artwork found months ago is still to see.
 *
 * @param fakePosition see [foundArtworks], as [mockData]: the itinerary and the map follow the same rule.
 */
fun Visit.photographed(history: List<HistoryItem>, fakePosition: Boolean, mockData: Boolean): Set<String> {
    // The history has no fractions of a second.
    val start = startedAt.truncatedTo(ChronoUnit.SECONDS)
    val found = history.filter { !it.entry.markedByHand && it.recognizedAt >= start }.foundArtworks(fakePosition, mockData)
    return found.mapTo(HashSet()) { it.artworkId }.apply { retainAll(itinerary.stops.flatMapTo(HashSet()) { it.artworkIds }) }
}

/**
 * What is true when the user asks for something. It is used and never saved.
 *
 * @property area null when the position is not known.
 * @property photoIds see [Visit.photoIds].
 */
data class VisitMoment(val area: SearchArea?, val photoIds: Set<String> = emptySet())

/**
 * The active itinerary of every user of this phone, one at a time. The order is computed only when the user asks for
 * something, never while they walk. The position is used and never saved.
 */
class VisitRepository(private val dao: VisitDao, private val history: HistoryRepository) {
    /** A change starts from the result of the one before. */
    private val writing = Mutex()

    /** Null when the user has not started any. The artworks seen with a photo are not in it. */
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

    suspend fun reorder(userId: String, moment: VisitMoment) = change(userId, moment) { it }

    suspend fun setReturns(userId: String, returns: Boolean, moment: VisitMoment) = change(userId, moment) { it.copy(returns = returns) }

    suspend fun remove(userId: String, stopId: String, moment: VisitMoment) = change(userId, moment) {
        if (it.canRemove) it.copy(chosenIds = it.chosenIds - stopId) else it
    }

    suspend fun restore(userId: String, stopId: String, moment: VisitMoment) = change(userId, moment) {
        it.copy(chosenIds = it.chosenIds - stopId + stopId)
    }

    /** "L'ho vista". The other stops keep their numbers. */
    suspend fun mark(userId: String, artworkId: String, moment: VisitMoment, now: Instant = Instant.now()) = writing.withLock {
        val stops = dao.find(userId)?.toVisit()?.itinerary?.stops ?: return@withLock
        val card = stops.flatMap { it.artworks }.find { it.artworkId == artworkId } ?: return@withLock
        val area = moment.area
        // The radius has the 300 m of the contract and the error of the position. A fake position is never a visit.
        val onSite = area != null && !area.simulated && card.location != null && distanceM(area.center, card.location) <= area.radiusM
        dao.mark(MarkRow(userId, artworkId, UUID.randomUUID().toString(), now.toEpochMilli(), onSite, area?.simulated ?: false))
    }

    suspend fun unmark(userId: String, artworkId: String) = writing.withLock { dao.unmark(userId, artworkId) }

    /**
     * The artworks marked by hand go in the history, then the copy is deleted. In this order nothing is lost: if the app is
     * closed in the middle, the itinerary is still there, and concluding it again writes the same entries.
     */
    suspend fun conclude(userId: String, photoIds: Set<String>) = writing.withLock {
        val visit = dao.find(userId)?.toVisit() ?: return@withLock
        history.saveMarked(userId, visit.copy(photoIds = photoIds).toSave())
        dao.close(userId)
    }

    /** The marks made by hand are lost, the photos stay in the history. */
    suspend fun abandon(userId: String) = writing.withLock { dao.close(userId) }

    private suspend fun change(userId: String, moment: VisitMoment, change: (Visit) -> Visit) = writing.withLock {
        val old = dao.find(userId)?.toVisit()?.copy(photoIds = moment.photoIds) ?: return@withLock
        dao.write(withContext(Dispatchers.Default) { change(old).orderedFrom(moment.area?.center) }.toRow(userId))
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

private fun VisitWithMarks.toVisit() = Visit(
    contractJson.decodeFromString(visit.itinerary),
    contractJson.decodeFromString(visit.chosenIds),
    visit.returns,
    visit.lengthM,
    Instant.ofEpochMilli(visit.startedAtMs),
    visit.mock,
    marks,
)
