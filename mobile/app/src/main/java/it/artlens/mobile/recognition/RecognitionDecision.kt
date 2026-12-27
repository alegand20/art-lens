package it.artlens.mobile.recognition

sealed interface LocalDecision {
    data class Recognized(val artworkId: String) : LocalDecision

    /** The photo goes to the edge. It does not mean that the artwork is unknown. */
    data class AskEdge(val reason: Reason) : LocalDecision

    enum class Reason { NO_CANDIDATES, WEAK_MATCH, AMBIGUOUS }
}

/**
 * Accepts the best candidate only when it is similar enough and clearly better than the second one.
 * The defaults are PROVISIONAL, agreed with the edge and stricter than the ones of the benchmark: a wrong artwork
 * accepted here is never corrected, while a rejected photo can still be recognized by the edge.
 */
class RecognitionDecision(
    private val minSimilarity: Float = 0.75f,
    private val minMargin: Float = 0.05f,
) {
    /** @param ranking output of [rankArtworks], best artwork first. */
    fun decide(ranking: List<CandidateScore>): LocalDecision {
        val best = ranking.firstOrNull() ?: return LocalDecision.AskEdge(LocalDecision.Reason.NO_CANDIDATES)
        if (best.similarity < minSimilarity) return LocalDecision.AskEdge(LocalDecision.Reason.WEAK_MATCH)
        val second = ranking.getOrNull(1)
        if (second != null && best.similarity - second.similarity < minMargin) {
            return LocalDecision.AskEdge(LocalDecision.Reason.AMBIGUOUS)
        }
        return LocalDecision.Recognized(best.artworkId)
    }
}
