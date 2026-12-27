package it.artlens.mobile.recognition

import org.junit.Assert.assertEquals
import org.junit.Test

class RecognitionDecisionTest {
    private val decision = RecognitionDecision(minSimilarity = 0.5f, minMargin = 0.25f)

    @Test
    fun `no candidates goes to the edge`() =
        assertEquals(askEdge(LocalDecision.Reason.NO_CANDIDATES), decide())

    @Test
    fun `weak best candidate goes to the edge`() =
        assertEquals(askEdge(LocalDecision.Reason.WEAK_MATCH), decide(0.49f, 0f))

    @Test
    fun `candidate exactly at both thresholds is recognized`() =
        assertEquals(LocalDecision.Recognized("0"), decide(0.5f, 0.25f))

    @Test
    fun `single candidate only needs the similarity`() =
        assertEquals(LocalDecision.Recognized("0"), decide(0.5f))

    @Test
    fun `two similar candidates are ambiguous`() =
        assertEquals(askEdge(LocalDecision.Reason.AMBIGUOUS), decide(0.9f, 0.7f))

    private fun decide(vararg similarities: Float) =
        decision.decide(similarities.mapIndexed { i, similarity -> CandidateScore("$i", similarity) })

    private fun askEdge(reason: LocalDecision.Reason) = LocalDecision.AskEdge(reason)
}
