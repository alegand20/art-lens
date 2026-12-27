package it.artlens.mobile.catalog

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.coroutines.executeAsync
import java.io.IOException
import java.time.Duration

/** Why the edge did not give a usable answer. The messages never contain the position or the token. */
sealed class EdgeException(message: String, cause: Throwable? = null) : IOException(message, cause) {
    class Unreachable(cause: IOException) : EdgeException("Edge not reachable", cause)

    /** Missing or expired token: only the local recognition is left. */
    class Unauthorized : EdgeException("Token refused by the edge")

    /** 429 or 503: another node, or the same one later, can answer. */
    class Unavailable(code: Int) : EdgeException("Edge temporarily unavailable, HTTP $code")

    class InvalidAnswer(reason: String, cause: Throwable? = null) : EdgeException(reason, cause)
}

/**
 * Client of one edge node.
 *
 * @param token Firebase token of the user, null until the login exists.
 */
class EdgeApi(
    private val baseUrl: HttpUrl,
    client: OkHttpClient = OkHttpClient(),
    private val token: suspend () -> String? = { null },
) {
    private val client = client.newBuilder()
        .connectTimeout(CONNECT_TIMEOUT)
        .callTimeout(CATALOG_TIMEOUT)
        .build()

    suspend fun nearbyArtworks(position: PointDto, radiusM: Int, limit: Int = MAX_ARTWORKS): NearbyCatalogDto {
        val url = baseUrl.newBuilder()
            .addPathSegments("v1/artworks")
            .addQueryParameter("lat", position.lat.toString())
            .addQueryParameter("lon", position.lon.toString())
            .addQueryParameter("radius_m", radiusM.toString())
            .addQueryParameter("limit", limit.toString())
            .build()
        val body = get(url)
        return try {
            contractJson.decodeFromString<NearbyCatalogDto>(body)
        } catch (e: IllegalArgumentException) {
            // The original message could contain a piece of the answer.
            throw EdgeException.InvalidAnswer("The catalogue does not follow the API contract: ${e::class.simpleName}")
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun get(url: HttpUrl): String {
        val request = Request.Builder().url(url)
        token()?.let { request.header("Authorization", "Bearer $it") }
        return withContext(Dispatchers.IO) {
            try {
                client.newCall(request.build()).executeAsync().use { response ->
                    when (response.code) {
                        200 -> response.body.string()
                        401 -> throw EdgeException.Unauthorized()
                        429, 503 -> throw EdgeException.Unavailable(response.code)
                        else -> throw EdgeException.InvalidAnswer("Unexpected answer, HTTP ${response.code}")
                    }
                }
            } catch (e: EdgeException) {
                throw e
            } catch (e: IOException) {
                throw EdgeException.Unreachable(e)
            }
        }
    }

    private companion object {
        val CONNECT_TIMEOUT: Duration = Duration.ofSeconds(2)
        val CATALOG_TIMEOUT: Duration = Duration.ofSeconds(15)
        const val MAX_ARTWORKS = 50
    }
}
