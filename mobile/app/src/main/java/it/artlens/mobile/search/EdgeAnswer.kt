package it.artlens.mobile.search

import it.artlens.mobile.catalog.EdgeException

/**
 * A finished search.
 *
 * @property resolvedBy `edge` or `cloud`.
 * @property mock true when the answer is invented by tools/mock_edge.py.
 */
data class EdgeAnswer(val outcome: Outcome, val resolvedBy: String, val mock: Boolean) {
    sealed interface Outcome {
        val artwork: FoundArtworkDto?
    }

    data class Recognized(override val artwork: FoundArtworkDto) : Outcome

    /** Never shown as certain. The proposal may be missing. */
    data class Uncertain(override val artwork: FoundArtworkDto?) : Outcome

    data object Unknown : Outcome {
        override val artwork = null
    }
}

/** Refuses an answer that is not about this request or that says more than it can prove. */
fun RecognitionResultDto.toAnswer(request: SearchRequest, mock: Boolean): EdgeAnswer {
    if (requestId != request.requestId) throw EdgeException.InvalidAnswer("Answer of another request")
    if (status == "processing") throw EdgeException.StillSearching()
    if (artwork != null && request.excluded.any { it.artworkId == artwork.artworkId }) {
        throw EdgeException.InvalidAnswer("The answer is an artwork refused by the user")
    }
    val outcome = when (status) {
        "recognized" -> {
            if (artwork?.verificationStatus != "verified") throw EdgeException.InvalidAnswer("Recognized without a verified card")
            EdgeAnswer.Recognized(artwork)
        }
        "uncertain" -> EdgeAnswer.Uncertain(artwork)
        "unknown" -> EdgeAnswer.Unknown
        else -> throw EdgeException.InvalidAnswer("Unknown status")
    }
    return EdgeAnswer(outcome, resolvedBy ?: throw EdgeException.InvalidAnswer("Missing resolved_by"), mock)
}
