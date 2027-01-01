package it.artlens.mobile.network

import java.io.IOException

/** Why an edge or the cloud did not give a usable answer. The messages never contain the position or the token. */
sealed class ApiException(message: String, cause: Throwable? = null) : IOException(message, cause) {
    /** Every other server would refuse the same user. */
    val isAboutUser: Boolean get() = this is NoToken || this is Unauthorized

    class Unreachable(cause: IOException) : ApiException("Server not reachable", cause)

    /** Connected, but no answer within the limit. */
    class TooSlow(cause: IOException) : ApiException("The server did not answer in time", cause)

    /** The token cannot be renewed without Internet: only the local recognition is left. */
    class NoToken : ApiException("No valid token")

    /** Refused also after a new token. */
    class Unauthorized : ApiException("Token refused by the server")

    /** 429 or 503: another node, or the same one later, can answer. */
    class Unavailable(code: Int) : ApiException("Server temporarily unavailable, HTTP $code") {
        /** Too many requests now, instead of a problem. */
        val busy = code == 429
    }

    /** The cloud never gave the address of an edge, or it has none. */
    class NoNode : ApiException("No edge node known")

    /** The edge found nothing and could not reach the cloud. It does not mean that the artwork is unknown. */
    class CloudUnreachable : ApiException("The edge did not reach the cloud")

    /**
     * The cloud has the photo but has not finished. The contract says to ask the cloud for the outcome and not to send
     * the photo again.
     */
    class StillSearching : ApiException("The cloud has not finished yet")

    /** For example a request that the cloud never received. */
    class NotFound : ApiException("Not found by the server")

    /** 400 or 413: the same photo would be refused again. */
    class Refused(code: Int) : ApiException("Request refused by the server, HTTP $code")

    class InvalidAnswer(reason: String, cause: Throwable? = null) : ApiException(reason, cause)
}
