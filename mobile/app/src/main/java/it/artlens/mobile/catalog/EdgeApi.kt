package it.artlens.mobile.catalog

import it.artlens.mobile.search.EdgeAnswer
import it.artlens.mobile.search.ErrorDto
import it.artlens.mobile.search.RecognitionResultDto
import it.artlens.mobile.search.SearchRequest
import it.artlens.mobile.search.toAnswer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.coroutines.executeAsync
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.time.Duration

/** Why the edge did not give a usable answer. The messages never contain the position or the token. */
sealed class EdgeException(message: String, cause: Throwable? = null) : IOException(message, cause) {
    class Unreachable(cause: IOException) : EdgeException("Edge not reachable", cause)

    /** Connected, but no answer within the limit. */
    class TooSlow(cause: IOException) : EdgeException("The edge did not answer in time", cause)

    /** The token cannot be renewed without Internet: only the local recognition is left. */
    class NoToken : EdgeException("No valid token")

    /** Refused also after a new token. */
    class Unauthorized : EdgeException("Token refused by the edge")

    /** 429 or 503: another node, or the same one later, can answer. */
    class Unavailable(code: Int) : EdgeException("Edge temporarily unavailable, HTTP $code")

    /** The edge found nothing and could not reach the cloud. It does not mean that the artwork is unknown. */
    class CloudUnreachable : EdgeException("The edge did not reach the cloud")

    /**
     * The cloud has the photo but has not finished. The contract says to ask the cloud for the outcome and not to send
     * the photo again. The app cannot do it until it can call the cloud.
     */
    class StillSearching : EdgeException("The cloud has not finished yet")

    /** 400 or 413: the same photo would be refused again. */
    class Refused(code: Int) : EdgeException("Request refused by the edge, HTTP $code")

    class InvalidAnswer(reason: String, cause: Throwable? = null) : EdgeException(reason, cause)

    /** False when the edge compared the photo or the cloud is still doing it: they are more reliable than the phone. */
    val nobodySearched: Boolean
        get() = when (this) {
            is CloudUnreachable, is StillSearching -> false
            is Unreachable, is TooSlow, is NoToken, is Unauthorized, is Unavailable, is Refused, is InvalidAnswer -> true
        }
}

/**
 * Client of one edge node.
 *
 * @param token Firebase token of the user. It receives true when the edge refused the last one and a new one is needed.
 * With null the request has no token.
 */
class EdgeApi(
    private val baseUrl: HttpUrl,
    client: OkHttpClient = OkHttpClient(),
    recognizeTimeout: Duration = RECOGNIZE_TIMEOUT,
    private val token: suspend (refresh: Boolean) -> String? = { null },
) {
    private val client = client.newBuilder()
        .connectTimeout(CONNECT_TIMEOUT)
        .callTimeout(CATALOG_TIMEOUT)
        .build()

    /** Only the total time counts: the edge may be silent for long while it waits for the cloud. */
    private val recognizeClient = this.client.newBuilder()
        .readTimeout(Duration.ZERO)
        .writeTimeout(Duration.ZERO)
        .callTimeout(recognizeTimeout)
        .build()

    suspend fun nearbyArtworks(position: PointDto, radiusM: Int, limit: Int = MAX_ARTWORKS): NearbyCatalogDto {
        val url = baseUrl.newBuilder()
            .addPathSegments("v1/artworks")
            .addQueryParameter("lat", position.lat.toString())
            .addQueryParameter("lon", position.lon.toString())
            .addQueryParameter("radius_m", radiusM.toString())
            .addQueryParameter("limit", limit.toString())
            .build()
        return execute(client, Request.Builder().url(url)) { it.decode<NearbyCatalogDto>() }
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
        val url = baseUrl.newBuilder().addPathSegments("v1/recognize").build()
        return execute(recognizeClient, Request.Builder().url(url).post(body)) { response ->
            response.decode<RecognitionResultDto>().toAnswer(request, mock = response.header(MOCK_HEADER) != null)
        }
    }

    /** A refused token is renewed once. The edge did nothing yet, so the same request can be sent again. */
    private suspend fun <T> execute(client: OkHttpClient, request: Request.Builder, read: (Response) -> T): T {
        val token = token(false)
        return try {
            send(client, request, token, read)
        } catch (e: EdgeException.Unauthorized) {
            if (token == null) throw e
            send(client, request, token(true), read)
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun <T> send(client: OkHttpClient, request: Request.Builder, token: String?, read: (Response) -> T): T {
        token?.let { request.header("Authorization", "Bearer $it") }
        return withContext(Dispatchers.IO) {
            try {
                client.newCall(request.build()).executeAsync().use { response ->
                    if (response.code == 200) read(response) else throw response.toException()
                }
            } catch (e: EdgeException) {
                throw e
            } catch (e: SocketTimeoutException) {
                throw EdgeException.Unreachable(e)
            } catch (e: InterruptedIOException) {
                // OkHttp throws it when the time of the whole call is over.
                throw EdgeException.TooSlow(e)
            } catch (e: IOException) {
                throw EdgeException.Unreachable(e)
            }
        }
    }

    private inline fun <reified T> Response.decode(): T {
        val text = body.string()
        return try {
            contractJson.decodeFromString<T>(text)
        } catch (e: IllegalArgumentException) {
            // The original message could contain a piece of the answer.
            throw EdgeException.InvalidAnswer("The answer does not follow the API contract: ${e::class.simpleName}")
        }
    }

    private fun Response.toException(): EdgeException = when (code) {
        202 -> EdgeException.StillSearching()
        400, 413 -> EdgeException.Refused(code)
        401, 403 -> EdgeException.Unauthorized()
        429 -> EdgeException.Unavailable(code)
        503 -> when (errorCode()) {
            "cloud_unavailable" -> EdgeException.CloudUnreachable()
            "cloud_timeout" -> EdgeException.StillSearching()
            else -> EdgeException.Unavailable(code)
        }
        else -> EdgeException.InvalidAnswer("Unexpected answer, HTTP $code")
    }

    /** Null when the error does not come from the edge, for example from a proxy. */
    private fun Response.errorCode(): String? = try {
        decode<ErrorDto>().error.code
    } catch (_: EdgeException.InvalidAnswer) {
        null
    }

    private companion object {
        val CONNECT_TIMEOUT: Duration = Duration.ofSeconds(2)
        val CATALOG_TIMEOUT: Duration = Duration.ofSeconds(15)

        /** Initial value of the architecture: longer than the 40 seconds that the edge gives to the cloud. */
        val RECOGNIZE_TIMEOUT: Duration = Duration.ofSeconds(50)
        const val MAX_ARTWORKS = 50

        /** Only tools/mock_edge.py sends it, it is not in the contract. */
        const val MOCK_HEADER = "X-Mock-Edge"
    }
}
