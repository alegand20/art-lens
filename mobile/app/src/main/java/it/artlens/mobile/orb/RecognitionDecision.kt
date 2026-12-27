package it.artlens.mobile.orb

/** Best result of an artwork among all its reference images. */
data class CandidateScore(val artworkId: String, val inliers: Int)

sealed interface LocalDecision {
    data class Recognized(val artworkId: String) : LocalDecision

    /** The photo goes to the edge. It does not mean that the artwork is unknown. */
    data class AskEdge(val reason: Reason) : LocalDecision

    enum class Reason { NO_CANDIDATES, WEAK_MATCH, AMBIGUOUS }
}

/**
 * Accepts the best candidate only when it is strong enough and clearly better than the second one.
 * The defaults are PROVISIONAL, to be tuned on photos that are not used for the final evaluation.
 * Inliers are not a probability.
 */
class RecognitionDecision(
    private val minInliers: Int = 15,
    private val minRatioToSecond: Double = 1.5,
) {
    /** @param scores one entry per artwork, in any order. */
    fun decide(scores: List<CandidateScore>): LocalDecision {
        val sorted = scores.sortedByDescending { it.inliers }
        val best = sorted.firstOrNull() ?: return LocalDecision.AskEdge(LocalDecision.Reason.NO_CANDIDATES)
        if (best.inliers < minInliers) return LocalDecision.AskEdge(LocalDecision.Reason.WEAK_MATCH)
        val second = sorted.getOrNull(1)
        if (second != null && best.inliers < second.inliers * minRatioToSecond) {
            return LocalDecision.AskEdge(LocalDecision.Reason.AMBIGUOUS)
        }
        return LocalDecision.Recognized(best.artworkId)
    }
}
