package it.artlens.mobile.testscreen

import it.artlens.mobile.history.HistoryEntryDto
import it.artlens.mobile.network.contractJson
import it.artlens.mobile.recognition.LocalDecision
import it.artlens.mobile.recognition.PhotoQuality
import it.artlens.mobile.recognition.PhotoQuality.Problem
import it.artlens.mobile.search.SearchAnswer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import kotlin.time.Duration

/** When a photo is bad and when the user is told. */
class QualityProblemTest {
    private val card = contractJson
        .decodeFromString<HistoryEntryDto>(File("../../contracts/fixtures/history_entry.json").readText()).artwork
    private val blurred = PhotoQuality(sharpness = 0.3f, light = 200)

    @Test
    fun `sharp and bright is good, also exactly on the limits`() {
        assertNull(PhotoQuality(0.76f, 208).problem)
        assertNull(PhotoQuality(PhotoQuality.MIN_SHARPNESS, PhotoQuality.MIN_LIGHT).problem)
    }

    @Test
    fun `blurred or dark`() {
        assertEquals(Problem.BLURRED, blurred.problem)
        assertEquals(Problem.TOO_DARK, PhotoQuality(0.9f, 10).problem)
        assertEquals("in the dark the sharpness means nothing", Problem.TOO_DARK, PhotoQuality(0.1f, 10).problem)
    }

    @Test
    fun `without edges it is not called blurred`() = assertNull(PhotoQuality(null, 200).problem)

    @Test
    fun `the user is told only when the phone is not enough`() {
        val sure = LocalDecision.Recognized("a")
        val notSure = LocalDecision.AskEdge(LocalDecision.Reason.WEAK_MATCH)
        assertNull(result(sure, search = null).qualityProblem)
        assertEquals(Problem.BLURRED, result(notSure, search = null).qualityProblem)
        assertEquals("not compared", Problem.BLURRED, result(null, search = null).qualityProblem)
        assertEquals("refused by the user", Problem.BLURRED, result(sure, SearchState.Cancelled).qualityProblem)
        val unknown = SearchState.Answered(SearchAnswer(SearchAnswer.Unknown, "cloud", mock = false), Duration.ZERO)
        assertEquals("not found", Problem.BLURRED, result(notSure, unknown).qualityProblem)
        val found = SearchState.Answered(SearchAnswer(SearchAnswer.Recognized(card), "edge", mock = false), Duration.ZERO)
        assertNull("found by the edge", result(notSure, found).qualityProblem)
        assertNull("not measured", result(notSure, search = null).copy(quality = null).qualityProblem)
    }

    @Test
    fun `a photo that waits for the user shows and saves no artwork`() {
        val paused = result(LocalDecision.AskEdge(LocalDecision.Reason.INCOMPLETE_LIST), SearchState.Paused)
        assertNull(paused.shownArtwork)
        assertNull(paused.toHistoryNote())
    }

    private fun result(decision: LocalDecision?, search: SearchState?) = PhotoResult(
        number = 1,
        thumbnail = null,
        report = decision?.let { PhotoReport(listOf(RankedArtwork("a", "A", 0.9f)), it, Duration.ZERO, Duration.ZERO, Duration.ZERO) },
        search = search,
        quality = blurred,
    )
}
