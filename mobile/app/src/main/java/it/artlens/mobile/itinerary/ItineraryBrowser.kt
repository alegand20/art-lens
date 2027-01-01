package it.artlens.mobile.itinerary

import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.location.distanceM
import it.artlens.mobile.network.ApiException
import it.artlens.mobile.nodes.EdgeNode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * @property offer null until somebody answers. It stays when an update fails.
 * @property problem why the last update failed.
 * @property opened the last itinerary that the user looked at.
 * @property refreshes how many times something was asked: the images that did not arrive are asked again too.
 */
data class ItinerariesState(
    val offer: ItineraryOffer? = null,
    val loading: Boolean = false,
    val problem: ApiException? = null,
    val opened: OpenedItinerary? = null,
    val refreshes: Int = 0,
) {
    val isMock: Boolean get() = offer?.mock == true || opened?.answer?.mock == true
}

/**
 * One itinerary, as this user wants it.
 *
 * @property answer null until it arrives.
 * @property removed stops that the user does not want to see. Only the phone knows it.
 * @property problem why it did not arrive.
 */
data class OpenedItinerary(
    val id: String,
    val answer: Received<ItineraryDto>? = null,
    val removed: Set<String> = emptySet(),
    val problem: ApiException? = null,
) {
    val chosenStops: List<StopDto> get() = answer?.value?.stops.orEmpty().filter { it.stopId !in removed }

    /** A visit needs a stop. */
    val canRemove: Boolean get() = chosenStops.size > 1
}

/**
 * The itineraries that the user can choose, and the one that they are looking at. Nothing is saved until it starts.
 *
 * @param position null when it is not known.
 * @param nodes edges to ask, in order of preference.
 * @param log what happened, without the position.
 */
class ItineraryBrowser(
    private val scope: CoroutineScope,
    private val finder: ItineraryFinder,
    private val position: () -> PointDto?,
    private val nodes: suspend () -> List<EdgeNode>,
    private val log: (String) -> Unit,
) {
    private val _state = MutableStateFlow(ItinerariesState())
    val state: StateFlow<ItinerariesState> = _state.asStateFlow()
    private var listing: Job? = null
    private var opening: Job? = null

    /** The old list stays until the new one arrives. */
    fun refresh() {
        listing?.cancel()
        listing = scope.launch {
            _state.update { it.copy(loading = true, refreshes = it.refreshes + 1) }
            try {
                val offer = finder.list(nodes(), position())
                log("list from=${offer.from?.nodeId ?: "cloud"} itineraries=${offer.itineraries.size} mock=${offer.mock}")
                _state.update { it.copy(offer = offer, loading = false, problem = null) }
            } catch (e: ApiException) {
                log("list failed: ${e.message}")
                _state.update { it.copy(loading = false, problem = e) }
            }
        }
    }

    /** Coming back to the same itinerary finds it as it was. After a failure it is asked again. */
    fun open(id: String) {
        val opened = _state.value.opened
        if (opened?.id == id && opened.problem == null) return
        opening?.cancel()
        _state.update { it.copy(opened = OpenedItinerary(id), refreshes = it.refreshes + 1) }
        opening = scope.launch {
            try {
                val answer = finder.open(id, _state.value.offer?.from)
                log("itinerary=$id stops=${answer.value.stops.size} mock=${answer.mock}")
                change { it.copy(answer = answer) }
            } catch (e: ApiException) {
                log("itinerary=$id failed: ${e.message}")
                change { it.copy(problem = e) }
            }
        }
    }

    fun remove(stopId: String) = change { if (it.canRemove) it.copy(removed = it.removed + stopId) else it }

    fun restore(stopId: String) = change { it.copy(removed = it.removed - stopId) }

    /** Another user must not see what the previous one was choosing. */
    fun forget() {
        listing?.cancel()
        opening?.cancel()
        _state.value = ItinerariesState()
    }

    private fun change(change: (OpenedItinerary) -> OpenedItinerary) = _state.update { it.copy(opened = it.opened?.let(change)) }
}

/** Their order in the answer has no meaning. @param from null when the position is not known: they stay as they are. */
fun List<StopDto>.closestFirst(from: PointDto?): List<StopDto> = if (from == null) this else sortedBy { distanceM(from, it.location) }
