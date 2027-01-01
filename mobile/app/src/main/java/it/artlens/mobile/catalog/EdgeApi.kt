package it.artlens.mobile.catalog

import it.artlens.mobile.itinerary.ItineraryDto
import it.artlens.mobile.itinerary.ItinerarySummaryDto
import it.artlens.mobile.itinerary.Received
import it.artlens.mobile.itinerary.itineraries
import it.artlens.mobile.itinerary.itinerary
import it.artlens.mobile.network.ApiClient
import it.artlens.mobile.network.decode
import it.artlens.mobile.search.SearchAnswer
import it.artlens.mobile.search.SearchRequest
import it.artlens.mobile.search.recognize
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.time.Duration

/** Client of one edge node. @param token see [ApiClient]. */
class EdgeApi(
    baseUrl: HttpUrl,
    client: OkHttpClient = OkHttpClient(),
    private val recognizeTimeout: Duration = RECOGNIZE_TIMEOUT,
    token: suspend (refresh: Boolean) -> String? = { null },
) {
    private val api = ApiClient(baseUrl, client, token)

    suspend fun nearbyArtworks(position: PointDto, radiusM: Int, limit: Int = MAX_ARTWORKS): NearbyCatalogDto {
        val url = api.url("v1/artworks")
            .addQueryParameter("lat", position.lat.toString())
            .addQueryParameter("lon", position.lon.toString())
            .addQueryParameter("radius_m", radiusM.toString())
            .addQueryParameter("limit", limit.toString())
            .build()
        return api.execute(Request.Builder().url(url), CATALOG_TIMEOUT) { it.decode<NearbyCatalogDto>() }
    }

    /** @param jpeg see [it.artlens.mobile.search.uploadJpeg]. */
    suspend fun recognize(jpeg: ByteArray, request: SearchRequest): SearchAnswer =
        api.recognize(jpeg, request, recognizeTimeout, ::isMock)

    suspend fun itineraries(position: PointDto?): Received<List<ItinerarySummaryDto>> = api.itineraries(position, ::isMock)

    suspend fun itinerary(id: String): Received<ItineraryDto> = api.itinerary(id, ::isMock)

    private fun isMock(response: Response): Boolean = response.header(MOCK_HEADER) != null

    private companion object {
        val CATALOG_TIMEOUT: Duration = Duration.ofSeconds(15)

        /** Longer than the 120 seconds that the edge gives to the cloud in the tests with Gemini. The time to send the photo counts too. */
        val RECOGNIZE_TIMEOUT: Duration = Duration.ofSeconds(150)
        const val MAX_ARTWORKS = 50

        /** Only tools/mock_edge.py sends it, it is not in the contract. */
        const val MOCK_HEADER = "X-Mock-Edge"
    }
}
