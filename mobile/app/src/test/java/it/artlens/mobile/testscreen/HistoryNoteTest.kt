package it.artlens.mobile.testscreen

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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.time.Instant
import kotlin.time.Duration

/** What goes in the history is what the screen shows. */
class HistoryNoteTest {
    private val card = contractJson
        .decodeFromString<HistoryEntryDto>(File("../../contracts/fixtures/history_entry.json").readText()).artwork
    private val other = card.copy(artworkId = "wd:Q1", name = "Other")
    private val request = SearchRequest(Instant.now(), SearchArea(PointDto(41.8902, 12.4922), 310.0, errorM = 10.0, simulated = false))

    @Test
    fun `recognized by the phone`() {
        val note = result(LocalDecision.Recognized(card.artworkId), search = null).toHistoryNote()!!
        assertEquals(request.requestId, note.requestId)
        assertEquals("mobile", note.resolvedBy)
        assertTrue(note.confirmed)
        assertEquals(card, note.card)
    }

    @Test
    fun `the answer of edge and cloud counts more than the phone`() {
        val note = result(search = answered(SearchAnswer.Recognized(other), "cloud")).toHistoryNote()!!
        assertEquals("cloud" to other, note.resolvedBy to note.card)
        assertEquals(false, result(search = answered(SearchAnswer.Uncertain(other), "edge")).toHistoryNote()!!.confirmed)
    }

    @Test
    fun `without an artwork nothing is saved`() {
        listOf(SearchAnswer.Unknown, SearchAnswer.Uncertain(null)).forEach {
            assertNull(result(search = answered(it, "cloud")).toHistoryNote())
        }
        listOf(null, SearchState.Cancelled, SearchState.Running(SearchStep.EDGE), failed(edgeSearched = true)).forEach {
            assertNull("$it", result(search = it).toHistoryNote())
        }
    }

    @Test
    fun `the proposal of the phone is saved as not confirmed`() {
        val note = result(search = failed(edgeSearched = false)).toHistoryNote()!!
        assertEquals(false, note.confirmed)
        assertEquals("mobile", note.resolvedBy)
    }

    private fun answered(outcome: SearchAnswer.Outcome, by: String) =
        SearchState.Answered(SearchAnswer(outcome, by, mock = false), Duration.ZERO)

    private fun failed(edgeSearched: Boolean) = SearchState.Failed(
        "test",
        canRetry = true,
        SearchFailure(ApiException.Unreachable(IOException()), SearchStep.CLOUD, edgeSearched, cloudHasPhoto = false),
    )

    private fun result(
        decision: LocalDecision = LocalDecision.AskEdge(LocalDecision.Reason.INCOMPLETE_LIST),
        search: SearchState?,
    ) = PhotoResult(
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
