package it.artlens.mobile.network

import it.artlens.mobile.search.ErrorDto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.coroutines.executeAsync
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.time.Duration

/** Clients must ignore unknown fields (API contract). */
val contractJson = Json { ignoreUnknownKeys = true }

/**
 * What the calls to the edges and to the cloud have in common: token, times and meaning of the errors.
 *
 * @param token Firebase token of the user. It receives true when the server refused the last one and a new one is needed.
 * With null the request has no token.
 */
class ApiClient(
    private val baseUrl: HttpUrl,
    client: OkHttpClient,
    private val token: suspend (refresh: Boolean) -> String?,
) {
    /** Only the total time of each call counts: a server may be silent for long while it waits for another one. */
    private val client = client.newBuilder()
        .connectTimeout(CONNECT_TIMEOUT)
        .readTimeout(Duration.ZERO)
        .writeTimeout(Duration.ZERO)
        .build()

    fun url(path: String): HttpUrl.Builder = baseUrl.newBuilder().addPathSegments(path)

    /**
     * A refused token is renewed once. The server did nothing yet, so the same request can be sent again.
     * Cancelling the coroutine closes the connection.
     */
    suspend fun <T> execute(request: Request.Builder, timeout: Duration, read: (Response) -> T): T {
        val token = token(false)
        return try {
            send(request, timeout, token, read)
        } catch (e: ApiException.Unauthorized) {
            if (token == null) throw e
            send(request, timeout, token(true), read)
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun <T> send(request: Request.Builder, timeout: Duration, token: String?, read: (Response) -> T): T {
        token?.let { request.header("Authorization", "Bearer $it") }
        // It makes a new client with the same connections, because the limit of the whole call belongs to the client.
        val client = client.newBuilder().callTimeout(timeout).build()
        return withContext(Dispatchers.IO) {
            try {
                client.newCall(request.build()).executeAsync().use { response ->
                    if (response.code == 200 || response.code == 204) read(response) else throw response.toException()
                }
            } catch (e: ApiException) {
                throw e
            } catch (e: SocketTimeoutException) {
                throw ApiException.Unreachable(e)
            } catch (e: InterruptedIOException) {
                // OkHttp throws it when the time of the whole call is over.
                throw ApiException.TooSlow(e)
            } catch (e: IOException) {
                throw ApiException.Unreachable(e)
            }
        }
    }

    private fun Response.toException(): ApiException = when (code) {
        202 -> ApiException.StillSearching()
        400, 413 -> ApiException.Refused(code)
        401, 403 -> ApiException.Unauthorized()
        404 -> ApiException.NotFound()
        429 -> ApiException.Unavailable(code)
        // From a proxy, such as the one of Tailscale, in front of a server that is off.
        502 -> ApiException.Unreachable(IOException("HTTP $code"))
        503 -> when (errorCode()) {
            "cloud_unavailable" -> ApiException.CloudUnreachable()
            "cloud_timeout" -> ApiException.StillSearching()
            else -> ApiException.Unavailable(code)
        }
        else -> ApiException.InvalidAnswer("Unexpected answer, HTTP $code")
    }

    /** Null when the error does not follow the contract, for example because it comes from a proxy. */
    private fun Response.errorCode(): String? = try {
        decode<ErrorDto>().error.code
    } catch (_: ApiException.InvalidAnswer) {
        null
    }

    private companion object {
        val CONNECT_TIMEOUT: Duration = Duration.ofSeconds(2)
    }
}

inline fun <reified T> Response.decode(): T {
    val text = body.string()
    return try {
        contractJson.decodeFromString<T>(text)
    } catch (e: IllegalArgumentException) {
        // The original message could contain a piece of the answer.
        throw ApiException.InvalidAnswer("The answer does not follow the API contract: ${e::class.simpleName}")
    }
}
