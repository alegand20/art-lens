package it.artlens.mobile.orb

import org.junit.Assert.assertEquals
import org.junit.Test

class RecognitionDecisionTest {
    private val decision = RecognitionDecision(minInliers = 15, minRatioToSecond = 1.5)

    @Test
    fun `no candidates goes to the edge`() =
        assertEquals(askEdge(LocalDecision.Reason.NO_CANDIDATES), decision.decide(emptyList()))

    @Test
    fun `weak best candidate goes to the edge`() =
        assertEquals(askEdge(LocalDecision.Reason.WEAK_MATCH), decide("a" to 14, "b" to 0))

    @Test
    fun `single candidate at the threshold is recognized`() =
        assertEquals(LocalDecision.Recognized("a"), decide("a" to 15))

    @Test
    fun `two similar candidates are ambiguous`() =
        assertEquals(askEdge(LocalDecision.Reason.AMBIGUOUS), decide("a" to 40, "b" to 30))

    @Test
    fun `equal candidates are ambiguous`() =
        assertEquals(askEdge(LocalDecision.Reason.AMBIGUOUS), decide("a" to 40, "b" to 40))

    @Test
    fun `clear winner is recognized in any order`() =
        assertEquals(LocalDecision.Recognized("b"), decide("a" to 20, "b" to 30, "c" to 3))

    private fun decide(vararg scores: Pair<String, Int>) =
        decision.decide(scores.map { (id, inliers) -> CandidateScore(id, inliers) })

    private fun askEdge(reason: LocalDecision.Reason) = LocalDecision.AskEdge(reason)
}
