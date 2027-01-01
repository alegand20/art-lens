package it.artlens.mobile.itinerary

import it.artlens.mobile.R
import it.artlens.mobile.catalog.EdgeApi
import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.network.ApiException
import it.artlens.mobile.nodes.CloudApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** What the two screens of the itineraries show, with an invented cloud and the examples of the contract. */
class ItineraryBrowserTest {
    private val cloud = MockWebServer()
    private val scope = CoroutineScope(Dispatchers.Default)
    private val list = fixture("itineraries")
    private val whole = fixture("itinerary")
    private val browser by lazy {
        ItineraryBrowser(scope, ItineraryFinder(CloudApi(cloud.url("/")), { EdgeApi(it.url) }), position = { null }, nodes = { emptyList() }, log = {})
    }

    @Before
    fun start() = cloud.start()

    @After
    fun stop() {
        scope.cancel()
        cloud.close()
    }

    @Test
    fun `a failed update keeps the old list and a good one replaces it`() {
        refresh(MockResponse(code = 503))
        assertNull(state.offer)
        assertTrue(state.problem is ApiException.Unavailable)
        refresh(MockResponse(body = list))
        assertNull(state.problem)
        assertEquals(2, state.offer?.itineraries?.size)
        refresh(MockResponse(code = 503))
        assertEquals(2, state.offer?.itineraries?.size)
        assertTrue(state.problem is ApiException.Unavailable)
        refresh(MockResponse(body = "{\"itineraries\":[]}"))
        assertEquals(0, state.offer?.itineraries?.size)
    }

    @Test
    fun `stops can be removed and put back, but one must be left`() {
        open(MockResponse(body = whole))
        assertEquals(listOf(COLOSSEO, MUSEUM), chosen())
        browser.remove(COLOSSEO)
        assertEquals(listOf(MUSEUM), chosen())
        assertFalse(state.opened!!.canRemove)
        browser.remove(MUSEUM)
        assertEquals("the last one stays", listOf(MUSEUM), chosen())
        browser.restore(COLOSSEO)
        assertEquals("each one in its place", listOf(COLOSSEO, MUSEUM), chosen())
    }

    @Test
    fun `coming back finds the itinerary as it was`() {
        open(MockResponse(body = whole))
        browser.remove(COLOSSEO)
        browser.open(ID)
        assertEquals(listOf(MUSEUM), chosen())
        assertEquals("it is not asked again", 1, cloud.requestCount)
    }

    @Test
    fun `after a failure it is asked again`() {
        open(MockResponse(code = 503))
        assertTrue(state.opened?.problem is ApiException.Unavailable)
        open(MockResponse(body = whole))
        assertEquals(2, chosen().size)
    }

    @Test
    fun `the answer of an itinerary already closed does not open again`() {
        cloud.enqueue(MockResponse.Builder().body(whole).headersDelay(500, TimeUnit.MILLISECONDS).build())
        browser.open(ID)
        cloud.takeRequest()
        cloud.enqueue(MockResponse(code = 404))
        browser.open("another")
        await { it.opened?.problem != null }
        Thread.sleep(700)
        assertEquals("another", state.opened?.id)
        assertNull(state.opened?.answer)
    }

    @Test
    fun `another user starts from nothing`() {
        refresh(MockResponse(body = list))
        open(MockResponse(body = whole))
        browser.remove(COLOSSEO)
        browser.forget()
        assertEquals(ItinerariesState(), state)
    }

    @Test
    fun `invented data are always declared`() {
        assertFalse(state.isMock)
        // The address of this cloud can only be a mock.
        refresh(MockResponse(body = list))
        assertTrue(state.isMock)
        browser.forget()
        open(MockResponse(body = whole))
        assertTrue("also after a restart, without the list", state.isMock)
    }

    @Test
    fun `the stops are sorted from the closest one, only with a position`() {
        open(MockResponse(body = whole))
        val stops = state.opened!!.chosenStops
        assertEquals(listOf(MUSEUM, COLOSSEO), stops.closestFirst(PointDto(41.8990, 12.4730)).map { it.stopId })
        assertEquals(listOf(COLOSSEO, MUSEUM), stops.closestFirst(PointDto(41.8900, 12.4920)).map { it.stopId })
        assertEquals(stops, stops.closestFirst(null))
        assertEquals("a museum has its own name", listOf(true, false), stops.map { it.isOneArtwork })
        assertTrue("whatever its ID is", stops.first().copy(stopId = "sample-arena").isOneArtwork)
        assertFalse("a church with one painting", stops.first().copy(name = "Church").isOneArtwork)
    }

    @Test
    fun `every problem has its words`() {
        assertEquals(R.string.itineraries_refused, problemLabel(ApiException.Unauthorized(), R.string.itinerary_failed))
        assertEquals(R.string.itinerary_gone, problemLabel(ApiException.NotFound(), R.string.itinerary_failed))
        assertEquals(R.string.itinerary_failed, problemLabel(ApiException.Unreachable(IOException()), R.string.itinerary_failed))
        assertEquals(R.string.itineraries_failed, problemLabel(ApiException.NoToken(), R.string.itineraries_failed))
    }

    private val state get() = browser.state.value

    private fun chosen() = state.opened!!.chosenStops.map { it.stopId }

    private fun refresh(answer: MockResponse) {
        cloud.enqueue(answer)
        val before = state.refreshes
        browser.refresh()
        await { it.refreshes > before && !it.loading }
    }

    private fun open(answer: MockResponse) {
        cloud.enqueue(answer)
        browser.open(ID)
        await { it.opened?.answer != null || it.opened?.problem != null }
    }

    private fun await(done: (ItinerariesState) -> Boolean) = runBlocking { withTimeout(5_000) { browser.state.first(done) } }

    private fun fixture(name: String) = File("../../contracts/fixtures/$name.json").readText()

    private companion object {
        const val ID = "6f1c2a9e-3b7d-4c58-9e21-7d4e5f6a8b90"
        const val COLOSSEO = "wd:Q10285"
        const val MUSEUM = "museo-di-esempio"
    }
}
