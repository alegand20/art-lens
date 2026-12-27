package it.artlens.mobile.recognition

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ArtworkRankingTest {
    private val photo = floatArrayOf(1f, 0f)

    @Test
    fun `the score is the one of the closest reference and the best artwork is first`() {
        val far = ArtworkVectors("far", listOf(floatArrayOf(0f, 1f)))
        val close = ArtworkVectors("close", listOf(floatArrayOf(0f, 1f), floatArrayOf(0.8f, 0.6f)))
        assertEquals(
            listOf(CandidateScore("close", 0.8f), CandidateScore("far", 0f)),
            rankArtworks(photo, listOf(far, close)),
        )
    }

    @Test
    fun `artworks without references are left out`() =
        assertEquals(emptyList<CandidateScore>(), rankArtworks(photo, listOf(ArtworkVectors("empty", emptyList()))))

    @Test
    fun `vectors of different models are refused`() {
        val other = ArtworkVectors("other", listOf(floatArrayOf(1f, 0f, 0f)))
        assertThrows(IllegalArgumentException::class.java) { rankArtworks(photo, listOf(other)) }
    }
}
