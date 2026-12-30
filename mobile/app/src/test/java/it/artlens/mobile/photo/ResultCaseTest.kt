package it.artlens.mobile.photo

import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.history.HistoryEntryDto
import it.artlens.mobile.location.SearchArea
import it.artlens.mobile.network.ApiException
import it.artlens.mobile.network.contractJson
import it.artlens.mobile.recognition.LocalDecision
import it.artlens.mobile.search.SearchAnswer
import it.artlens.mobile.search.SearchFailure
import it.artlens.mobile.search.SearchRequest
import it.artlens.mobile.search.SearchStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.time.Instant
import kotlin.time.Duration

/** Every case of the result: what is said and which buttons there are. */
class ResultCaseTest {
    private val card = contractJson
        .decodeFromString<HistoryEntryDto>(File("../../contracts/fixtures/history_entry.json").readText()).artwork
    private val request = SearchRequest(Instant.now(), SearchArea(PointDto(41.8902, 12.4922), 310.0, errorM = 10.0, simulated = false))
    private val sure = LocalDecision.Recognized(card.artworkId)
    private val notSure = LocalDecision.AskEdge(LocalDecision.Reason.WEAK_MATCH)
    private val proposal = LocalDecision.AskEdge(LocalDecision.Reason.INCOMPLETE_LIST)

    @Test
    fun `recognized by anybody`() {
        for (result in listOf(result(sure, search = null), answered(SearchAnswer.Recognized(card)))) {
            result.check(ResultCase.RECOGNIZED, ResultAction.SHOW_ON_MAP, ResultAction.REFUSE)
            assertEquals(card, result.card)
        }
        val nowhere = card.copy(location = null)
        answered(SearchAnswer.Recognized(nowhere)).check(ResultCase.RECOGNIZED, ResultAction.REFUSE)
    }

    @Test
    fun `uncertain, with and without a proposal`() {
        answered(SearchAnswer.Uncertain(card)).check(ResultCase.MAYBE, ResultAction.RETAKE, ResultAction.REFUSE)
        answered(SearchAnswer.Uncertain(null)).check(ResultCase.UNCERTAIN, ResultAction.RETAKE)
    }

    @Test
    fun `not found`() = answered(SearchAnswer.Unknown).check(ResultCase.NOT_FOUND, ResultAction.RETAKE)

    @Test
    fun `a bad photo waits for the user, who can only take it again or send it`() {
        val paused = result(notSure, SearchState.Paused)
        paused.check(ResultCase.NOT_SENT, ResultAction.RETAKE, ResultAction.SEND_ANYWAY)
        assertFalse(paused.canBeDeclaredPicture)
    }

    @Test
    fun `nobody gave an outcome`() {
        result(notSure, failed()).check(ResultCase.FAILED, ResultAction.RETRY)
        result(notSure, failed(canRetry = false)).check(ResultCase.FAILED, ResultAction.RETAKE)
    }

    @Test
    fun `the proposal of the phone is never recognized`() {
        val result = result(proposal, failed())
        result.check(ResultCase.FAILED, ResultAction.RETRY, ResultAction.REFUSE)
        assertEquals(card.artworkId, result.shownArtwork?.artworkId)
        assertEquals(false, result.toHistoryNote()?.confirmed)
    }

    @Test
    fun `cancelled and not readable`() {
        result(notSure, SearchState.Cancelled).check(ResultCase.CANCELLED, ResultAction.RETRY)
        PhotoResult(number = 1, thumbnail = null, unreadable = true).check(ResultCase.UNREADABLE, ResultAction.RETAKE)
    }

    @Test
    fun `only a photo taken live can be declared a picture`() {
        assertTrue(answered(SearchAnswer.Unknown).canBeDeclaredPicture)
        assertFalse(answered(SearchAnswer.Unknown).copy(request = request.asPicture()).canBeDeclaredPicture)
        assertFalse(result(notSure, SearchState.Running(SearchStep.EDGE)).canBeDeclaredPicture)
    }

    @Test
    fun `while waiting only what is known is shown`() {
        fun steps(step: SearchStep) = result(notSure, SearchState.Running(step)).also { it.check(ResultCase.WAITING, ResultAction.CANCEL) }.waitingSteps()
        assertEquals(listOf(WaitingStep(Searcher.PHONE, running = true)), null.waitingSteps())
        assertEquals(listOf(WaitingStep(Searcher.PHONE, false), WaitingStep(Searcher.EDGE, true)), steps(SearchStep.EDGE))
        val cloud = listOf(WaitingStep(Searcher.PHONE, false), WaitingStep(Searcher.EDGE, false), WaitingStep(Searcher.CLOUD, true))
        assertEquals(cloud, steps(SearchStep.CLOUD))
        assertEquals(cloud, steps(SearchStep.WAITING_FOR_CLOUD))
        result(notSure, search = null).check(ResultCase.WAITING)
    }

    private fun PhotoResult.check(case: ResultCase, vararg actions: ResultAction) {
        assertEquals(case, this.case)
        assertEquals(actions.toList(), this.actions)
    }

    private fun answered(outcome: SearchAnswer.Outcome) =
        result(notSure, SearchState.Answered(SearchAnswer(outcome, "edge", mock = false), Duration.ZERO))

    private fun failed(canRetry: Boolean = true) = SearchState.Failed(
        canRetry, SearchFailure(ApiException.Unreachable(IOException()), SearchStep.CLOUD, edgeSearched = false, cloudHasPhoto = false),
    )

    private fun result(decision: LocalDecision, search: SearchState?) = PhotoResult(
        number = 1,
        thumbnail = null,
        report = PhotoReport(
            listOf(RankedArtwork(card.artworkId, card.name, 0.9f)),
            decision, Duration.ZERO, Duration.ZERO, Duration.ZERO, bestCard = card,
        ),
        request = request,
        search = search,
    )
}
