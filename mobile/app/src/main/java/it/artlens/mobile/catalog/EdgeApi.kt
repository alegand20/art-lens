package it.artlens.mobile.catalog

import it.artlens.mobile.network.ApiClient
import it.artlens.mobile.network.contractJson
import it.artlens.mobile.network.decode
import it.artlens.mobile.search.EdgeAnswer
import it.artlens.mobile.search.RecognitionResultDto
import it.artlens.mobile.search.SearchRequest
import it.artlens.mobile.search.toAnswer
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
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

    /**
     * Cancelling the coroutine closes the connection, so the edge can avoid calling the cloud.
     *
     * @param jpeg see [it.artlens.mobile.search.uploadJpeg].
     */
    suspend fun recognize(jpeg: ByteArray, request: SearchRequest): EdgeAnswer {
        val metadata = contractJson.encodeToString(request.toMetadata()).encodeToByteArray()
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("image", "photo.jpg", jpeg.toRequestBody("image/jpeg".toMediaType()))
            .addFormDataPart("metadata", null, metadata.toRequestBody("application/json".toMediaType()))
            .build()
        return api.execute(Request.Builder().url(api.url("v1/recognize").build()).post(body), recognizeTimeout) { response ->
            response.decode<RecognitionResultDto>().toAnswer(request, mock = response.header(MOCK_HEADER) != null)
        }
    }

    private companion object {
        val CATALOG_TIMEOUT: Duration = Duration.ofSeconds(15)

        /** Initial value of the architecture: longer than the 40 seconds that the edge gives to the cloud. */
        val RECOGNIZE_TIMEOUT: Duration = Duration.ofSeconds(50)
        const val MAX_ARTWORKS = 50

        /** Only tools/mock_edge.py sends it, it is not in the contract. */
        const val MOCK_HEADER = "X-Mock-Edge"
    }
}
