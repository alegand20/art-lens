package it.artlens.mobile.nodes

import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.history.HistoryEntryDto
import it.artlens.mobile.history.HistoryPageDto
import it.artlens.mobile.history.toRequestJson
import it.artlens.mobile.itinerary.ItineraryDto
import it.artlens.mobile.itinerary.ItinerarySummaryDto
import it.artlens.mobile.itinerary.Received
import it.artlens.mobile.itinerary.itineraries
import it.artlens.mobile.itinerary.itinerary
import it.artlens.mobile.network.ApiClient
import it.artlens.mobile.network.addRoundedPosition
import it.artlens.mobile.network.decode
import it.artlens.mobile.search.RecognitionResultDto
import it.artlens.mobile.search.SearchAnswer
import it.artlens.mobile.search.SearchRequest
import it.artlens.mobile.search.recognize
import it.artlens.mobile.search.toAnswer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.time.Duration

/** Answer of `GET /v1/nodes`. Only the fields that the app uses. */
@Serializable
data class NodeListDto(val nodes: List<NodeDto>)

@Serializable
data class NodeDto(
    @SerialName("node_id") val nodeId: String,
    val center: PointDto,
    @SerialName("radius_m") val radiusM: Double,
    @SerialName("base_url") val baseUrl: String,
    val enabled: Boolean,
)

/**
 * The real cloud is on the Internet. On `localhost`, reached with "adb reverse", or on a private Tailscale network there
 * can only be a mock.
 */
val HttpUrl.isMockCloud: Boolean get() = host == "localhost" || host.endsWith(".ts.net")

/** Client of the cloud. @param token see [ApiClient]. */
class CloudApi(
    baseUrl: HttpUrl,
    client: OkHttpClient = OkHttpClient(),
    private val recognizeTimeout: Duration = RECOGNIZE_TIMEOUT,
    token: suspend (refresh: Boolean) -> String? = { null },
) {
    private val api = ApiClient(baseUrl, client, token)

    val isMock: Boolean = baseUrl.isMockCloud

    /** In order of preference for this position. */
    suspend fun nodes(position: PointDto): List<NodeDto> {
        val url = api.url("v1/nodes").addRoundedPosition(position).build()
        return api.execute(Request.Builder().url(url), SHORT_TIMEOUT) { it.decode<NodeListDto>() }.nodes
    }

    /** Used when no edge gives an outcome. @param jpeg see [it.artlens.mobile.search.uploadJpeg]. */
    suspend fun recognize(jpeg: ByteArray, request: SearchRequest): SearchAnswer =
        api.recognize(jpeg, request, recognizeTimeout, isMock = { isMock })

    /**
     * Outcome of a photo that the cloud already has, from the app or from an edge.
     *
     * @throws it.artlens.mobile.network.ApiException.StillSearching when it is not ready.
     */
    suspend fun outcome(request: SearchRequest): SearchAnswer {
        val url = api.url("v1/recognitions").addPathSegment(request.requestId).build()
        return api.execute(Request.Builder().url(url), SHORT_TIMEOUT) {
            it.decode<RecognitionResultDto>().toAnswer(request, isMock)
        }
    }

    /** Used when no edge has itineraries. */
    suspend fun itineraries(position: PointDto?): Received<List<ItinerarySummaryDto>> = api.itineraries(position, isMock = { isMock })

    suspend fun itinerary(id: String): Received<ItineraryDto> = api.itinerary(id, isMock = { isMock })

    /** Repeating it replaces the entry. */
    suspend fun saveHistoryEntry(requestId: String, entry: HistoryEntryDto) {
        val body = entry.toRequestJson().toRequestBody("application/json".toMediaType())
        api.execute(Request.Builder().url(historyUrl(requestId)).put(body), SHORT_TIMEOUT) { }
    }

    /** It succeeds also when the entry does not exist. */
    suspend fun removeHistoryEntry(requestId: String) =
        api.execute(Request.Builder().url(historyUrl(requestId)).delete(), SHORT_TIMEOUT) { }

    /** @param cursor of the previous page, null for the most recent entries. */
    suspend fun history(cursor: String?): HistoryPageDto {
        val url = api.url("v1/history").apply { cursor?.let { addQueryParameter("cursor", it) } }.build()
        return api.execute(Request.Builder().url(url), SHORT_TIMEOUT) { it.decode<HistoryPageDto>() }
    }

    private fun historyUrl(requestId: String) = api.url("v1/history").addPathSegment(requestId).build()

    private companion object {
        /** PROVISIONAL: the cloud may need some seconds to start. */
        val SHORT_TIMEOUT: Duration = Duration.ofSeconds(10)

        /** As for the edges. It must stay longer than the time after which Cloud Run closes a request. */
        val RECOGNIZE_TIMEOUT: Duration = Duration.ofSeconds(150)
    }
}
