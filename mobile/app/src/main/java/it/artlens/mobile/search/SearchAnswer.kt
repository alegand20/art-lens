package it.artlens.mobile.search

import it.artlens.mobile.catalog.ArtworkCardDto
import it.artlens.mobile.network.ApiException

/**
 * A finished search.
 *
 * @property resolvedBy `edge` or `cloud`.
 * @property mock true when the answer is invented by a mock.
 * @property metrics only for the measures.
 */
data class SearchAnswer(val outcome: Outcome, val resolvedBy: String, val mock: Boolean, val metrics: MetricsDto? = null) {
    sealed interface Outcome {
        val artwork: ArtworkCardDto?
    }

    data class Recognized(override val artwork: ArtworkCardDto) : Outcome

    /** Never shown as certain. The proposal may be missing. */
    data class Uncertain(override val artwork: ArtworkCardDto?) : Outcome

    data object Unknown : Outcome {
        override val artwork = null
    }
}

/** Refuses an answer that is not about this request or that says more than it can prove. */
fun RecognitionResultDto.toAnswer(request: SearchRequest, mock: Boolean): SearchAnswer {
    if (requestId != request.requestId) throw ApiException.InvalidAnswer("Answer of another request")
    if (status == "processing") throw ApiException.StillSearching()
    if (artwork != null && request.excluded.any { it.artworkId == artwork.artworkId }) {
        throw ApiException.InvalidAnswer("The answer is an artwork refused by the user")
    }
    val outcome = when (status) {
        "recognized" -> {
            if (artwork?.verificationStatus != "verified") throw ApiException.InvalidAnswer("Recognized without a verified card")
            SearchAnswer.Recognized(artwork)
        }
        "uncertain" -> SearchAnswer.Uncertain(artwork)
        "unknown" -> SearchAnswer.Unknown
        else -> throw ApiException.InvalidAnswer("Unknown status")
    }
    return SearchAnswer(outcome, resolvedBy ?: throw ApiException.InvalidAnswer("Missing resolved_by"), mock, metrics)
}
