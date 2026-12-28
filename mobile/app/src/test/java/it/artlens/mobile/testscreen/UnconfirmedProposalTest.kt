package it.artlens.mobile.testscreen

import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.location.SearchArea
import it.artlens.mobile.network.ApiException
import it.artlens.mobile.recognition.LocalDecision
import it.artlens.mobile.search.ArtworkName
import it.artlens.mobile.search.SearchRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.IOException
import java.time.Instant
import kotlin.time.Duration

/** "Forse è..., non confermato": only when nobody searched, never in place of a better answer. */
class UnconfirmedProposalTest {
    private val colosseum = ArtworkName("wd:Q10285", "Colosseo")
    private val area = SearchArea(PointDto(41.8902, 12.4922), 310.0, errorM = 10.0, simulated = true)
    private val request = SearchRequest(Instant.now(), area)

    @Test
    fun `the phone proposes only when nobody searched`() {
        val cause = IOException()
        listOf(
            ApiException.Unreachable(cause), ApiException.TooSlow(cause), ApiException.NoToken(),
            ApiException.Unauthorized(), ApiException.Unavailable(429), ApiException.InvalidAnswer("test"),
            ApiException.NoNode(),
        ).forEach { assertEquals(it.message, colosseum, result(failed(it)).unconfirmed) }
        listOf(ApiException.CloudUnreachable(), ApiException.StillSearching())
            .forEach { assertNull(it.message, result(failed(it)).unconfirmed) }
    }

    @Test
    fun `it is not shown while searching or after cancelling`() {
        listOf(EdgeSearch.Running, EdgeSearch.Cancelled, null).forEach { assertNull(result(it).unconfirmed) }
    }

    @Test
    fun `it can be refused and does not come back`() {
        val result = result(offline)
        assertEquals(colosseum, result.shownArtwork)
        assertNull(result.copy(request = request.without(colosseum)).unconfirmed)
    }

    @Test
    fun `the photo of a picture has no proposal`() =
        assertNull(result(offline).copy(request = request.asPicture()).unconfirmed)

    @Test
    fun `under the thresholds there is no proposal`() {
        listOf(LocalDecision.Reason.WEAK_MATCH, LocalDecision.Reason.AMBIGUOUS)
            .forEach { assertNull(result(offline, it).unconfirmed) }
    }

    private val offline = failed(ApiException.Unreachable(IOException()))

    private fun failed(e: ApiException) = EdgeSearch.Failed("test", canRetry = true, e.nobodySearched)

    private fun result(search: EdgeSearch?, reason: LocalDecision.Reason = LocalDecision.Reason.INCOMPLETE_LIST) = PhotoResult(
        number = 1,
        thumbnail = null,
        report = PhotoReport(
            listOf(RankedArtwork(colosseum.artworkId, colosseum.name, 0.9f)),
            LocalDecision.AskEdge(reason), Duration.ZERO, Duration.ZERO, Duration.ZERO,
        ),
        request = request,
        search = search,
    )
}
