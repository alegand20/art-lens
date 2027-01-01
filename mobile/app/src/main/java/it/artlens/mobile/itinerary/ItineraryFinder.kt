package it.artlens.mobile.itinerary

import it.artlens.mobile.catalog.EdgeApi
import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.network.ApiException
import it.artlens.mobile.nodes.CloudApi
import it.artlens.mobile.nodes.EdgeNode

/**
 * The itineraries that the user can choose. The list may be empty: it is not an error.
 *
 * @property from the edge that gave them, null for the cloud. It is the first one to be asked for the whole itinerary.
 */
data class ItineraryOffer(val itineraries: List<ItinerarySummaryDto>, val from: EdgeNode?, val mock: Boolean)

/**
 * Looks for the itineraries on the edges of the area, one after the other, and then on the cloud.
 *
 * @param onEdgeFailure called for every edge that does not give an answer.
 */
class ItineraryFinder(
    private val cloud: CloudApi,
    private val edge: (EdgeNode) -> EdgeApi,
    private val onEdgeFailure: (EdgeNode, ApiException) -> Unit = { _, _ -> },
) {
    /**
     * The first list that is not empty. An edge has none when it is new, or when no itinerary is completely in its area.
     *
     * @param nodes in order of preference, may be empty.
     * @throws ApiException when nobody has itineraries and the cloud does not answer: there may be some.
     */
    suspend fun list(nodes: List<EdgeNode>, position: PointDto?): ItineraryOffer {
        for (node in nodes) {
            val answer = askEdge(node) { it.itineraries(position) } ?: continue
            if (answer.value.isNotEmpty()) return ItineraryOffer(answer.value, node, answer.mock)
        }
        return try {
            cloud.itineraries(position).let { ItineraryOffer(it.value, from = null, it.mock) }
        } catch (_: ApiException.NotFound) {
            // A cloud of version 1.3 does not know the itineraries.
            ItineraryOffer(emptyList(), from = null, cloud.isMock)
        }
    }

    /**
     * The whole itinerary, from who gave the list or else from the cloud.
     *
     * @throws ApiException.NotFound when it does not exist any more.
     */
    suspend fun open(id: String, from: EdgeNode?): Received<ItineraryDto> =
        from?.let { node -> askEdge(node) { it.itinerary(id) } } ?: cloud.itinerary(id)

    /** Null when the next one must be asked. An edge of version 1.3 answers 404. */
    private suspend fun <T> askEdge(node: EdgeNode, ask: suspend (EdgeApi) -> Received<T>): Received<T>? = try {
        // The edge receives the itineraries from the same cloud that the app uses.
        ask(edge(node)).let { it.copy(mock = it.mock || cloud.isMock) }
    } catch (e: ApiException) {
        onEdgeFailure(node, e)
        if (e.isAboutUser) throw e
        null
    }
}
