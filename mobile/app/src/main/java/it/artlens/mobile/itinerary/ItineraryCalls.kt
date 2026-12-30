package it.artlens.mobile.itinerary

import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.network.ApiClient
import it.artlens.mobile.network.ApiException
import it.artlens.mobile.network.addRoundedPosition
import it.artlens.mobile.network.decode
import okhttp3.Request
import okhttp3.Response
import java.time.Duration

/** @property mock true when a mock invented the answer: it must never reach the real cloud. */
data class Received<T>(val value: T, val mock: Boolean)

/**
 * `GET /v1/itineraries`, the same on the edges and on the cloud. The server sorts them: from the closest one, or by title.
 *
 * @param position null when it is not known.
 */
suspend fun ApiClient.itineraries(position: PointDto?, isMock: (Response) -> Boolean): Received<List<ItinerarySummaryDto>> {
    val url = url("v1/itineraries").apply { position?.let { addRoundedPosition(it) } }.build()
    return execute(Request.Builder().url(url), TIMEOUT) { response ->
        val list = response.decode<ItineraryListDto>().itineraries
        verify(list.hasNoDoubles { it.itineraryId }) { "The same itinerary twice" }
        Received(list, isMock(response))
    }
}

/** `GET /v1/itineraries/{itinerary_id}`, the same on the edges and on the cloud. */
suspend fun ApiClient.itinerary(id: String, isMock: (Response) -> Boolean): Received<ItineraryDto> {
    val url = url("v1/itineraries").addPathSegment(id).build()
    return execute(Request.Builder().url(url), TIMEOUT) { response ->
        val itinerary = response.decode<ItineraryDto>()
        verify(itinerary.itineraryId == id) { "Another itinerary" }
        // The time to order the stops doubles with every one more.
        verify(itinerary.stops.size in 1..MAX_STOPS) { "Wrong number of stops" }
        verify(itinerary.stops.all { it.artworks.isNotEmpty() }) { "A stop without artworks" }
        verify(itinerary.stops.hasNoDoubles { it.stopId }) { "The same stop twice" }
        verify(itinerary.stops.flatMap { it.artworks }.hasNoDoubles { it.artworkId }) { "The same artwork twice" }
        Received(itinerary, isMock(response))
    }
}

/** Of the contract. */
const val MAX_STOPS = 10

/** PROVISIONAL: the cloud may need some seconds to start. */
private val TIMEOUT: Duration = Duration.ofSeconds(10)

private inline fun verify(valid: Boolean, problem: () -> String) {
    if (!valid) throw ApiException.InvalidAnswer(problem())
}

private fun <T> List<T>.hasNoDoubles(id: (T) -> String): Boolean = distinctBy(id).size == size
