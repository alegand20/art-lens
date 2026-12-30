package it.artlens.mobile.itinerary

import it.artlens.mobile.catalog.EdgeApi
import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.network.ApiException
import it.artlens.mobile.nodes.CloudApi
import it.artlens.mobile.nodes.EdgeNode
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/** Who is asked for the itineraries, with invented servers and the examples of the contract. */
class ItineraryFinderTest {
    private val first = MockWebServer()
    private val second = MockWebServer()
    private val cloud = MockWebServer()
    private val here = PointDto(41.89027, 12.49226)
    private val list = fixture("itineraries")
    private val whole = fixture("itinerary")
    private val empty = "{\"itineraries\":[]}"
    private val failed = mutableListOf<String>()
    private val nodes by lazy {
        listOf("first" to first, "second" to second).map { (name, server) -> EdgeNode(name, here, radiusM = 10_000.0, server.url("/")) }
    }

    @Before
    fun start() = listOf(first, second, cloud).forEach { it.start() }

    @After
    fun stop() = listOf(first, second, cloud).forEach { it.close() }

    @Test
    fun `the preferred edge gives the list, with a rounded position`() {
        first.enqueue(MockResponse(body = list))
        val offer = list()
        assertEquals(listOf("Capolavori di esempio", "Fontane di esempio"), offer.itineraries.map { it.title })
        assertEquals(listOf(2 to 3, 6 to 6), offer.itineraries.map { it.stopCount to it.artworkCount })
        assertEquals("first", offer.from?.nodeId)
        val request = first.takeRequest()
        assertEquals("/v1/itineraries?lat=41.890&lon=12.492", request.target)
        assertEquals("Bearer test-token", request.headers["Authorization"])
        assertEquals("nobody else is asked", 0, second.requestCount + cloud.requestCount)
    }

    @Test
    fun `without a position the list is asked without it`() {
        first.enqueue(MockResponse(body = list))
        assertEquals(2, list(position = null).itineraries.size)
        assertEquals("/v1/itineraries", first.takeRequest().target)
    }

    @Test
    fun `an edge of version 1_3, busy, broken or wrong leaves the turn to the next one`() {
        val twice = list.replace("b27e90d4-51c6-4f3a-8d0b-9a1c3e5f7082", "6f1c2a9e-3b7d-4c58-9e21-7d4e5f6a8b90")
        val problems = listOf(404, 429, 502, 503, 500).map { MockResponse(code = it) } + MockResponse(body = "<html></html>") + MockResponse(body = twice)
        problems.forEach {
            first.enqueue(it)
            second.enqueue(MockResponse(body = list))
            assertEquals("second", list().from?.nodeId)
        }
        assertEquals(List(problems.size) { "first" }, failed)
        assertEquals(0, cloud.requestCount)
    }

    @Test
    fun `an edge without itineraries leaves the turn to the next one, but it is not a failure`() {
        first.enqueue(MockResponse(body = empty))
        second.enqueue(MockResponse(body = list))
        assertEquals("second", list().from?.nodeId)
        assertTrue(failed.isEmpty())
    }

    @Test
    fun `the cloud is the last one`() {
        first.enqueue(MockResponse(code = 404))
        second.enqueue(MockResponse(body = empty))
        cloud.enqueue(MockResponse(body = list))
        val offer = list()
        assertEquals(2, offer.itineraries.size)
        assertNull(offer.from)
        cloud.enqueue(MockResponse(body = list))
        assertEquals("no edge known", 2, list(emptyList()).itineraries.size)
    }

    @Test
    fun `no itinerary at all is not an error, also with a cloud of version 1_3`() {
        listOf(MockResponse(body = empty), MockResponse(code = 404)).forEach {
            cloud.enqueue(it)
            assertTrue(list(emptyList()).itineraries.isEmpty())
        }
    }

    @Test
    fun `when the cloud does not answer nobody says that there are none`() {
        first.enqueue(MockResponse(body = empty))
        second.enqueue(MockResponse(code = 404))
        cloud.enqueue(MockResponse(code = 503))
        assertThrows(ApiException.Unavailable::class.java) { list() }
    }

    @Test
    fun `a refused user does not try the other servers`() {
        repeat(2) { first.enqueue(MockResponse(code = 401)) }
        assertThrows(ApiException.Unauthorized::class.java) { list() }
        repeat(2) { first.enqueue(MockResponse(code = 401)) }
        assertThrows(ApiException.Unauthorized::class.java) { open(nodes.first()) }
        assertEquals(0, second.requestCount + cloud.requestCount)
    }

    @Test
    fun `the whole itinerary comes from who gave the list`() {
        first.enqueue(MockResponse(body = whole))
        val itinerary = open(nodes.first()).value
        assertEquals("/v1/itineraries/$ID", first.takeRequest().target)
        assertEquals(listOf("Colosseo (esempio)", "Museo di esempio"), itinerary.stops.map { it.name })
        assertEquals(listOf(1, 2), itinerary.stops.map { it.artworks.size })
        assertEquals(0, cloud.requestCount)
        cloud.enqueue(MockResponse(body = whole))
        assertEquals(itinerary, open(from = null).value)
    }

    @Test
    fun `when the edge does not have it any more, or is off, the cloud is asked`() {
        first.enqueue(MockResponse(code = 404))
        cloud.enqueue(MockResponse(body = whole))
        assertEquals(ID, open(nodes.first()).value.itineraryId)
        val node = nodes.first()
        first.close()
        cloud.enqueue(MockResponse(body = whole))
        assertEquals(ID, open(node).value.itineraryId)
        cloud.enqueue(MockResponse(code = 404))
        assertThrows(ApiException.NotFound::class.java) { open(node) }
        assertEquals("the other edges are not asked", 0, second.requestCount)
    }

    @Test
    fun `a wrong itinerary is refused`() {
        val stops = whole.substringAfter("\"stops\": [").substringBeforeLast("]")
        val wrong = mapOf(
            "Another itinerary" to whole.replace(ID, "b27e90d4-51c6-4f3a-8d0b-9a1c3e5f7082"),
            "Wrong number of stops" to whole.replace(stops, ""),
            "The same stop twice" to whole.replace("museo-di-esempio", "wd:Q10285"),
            "The same artwork twice" to whole.replace("art:9e4d1b36-2f70-4a5c-b8c3-5a6e7f8091d2", "art:1c5a7e20-6b3d-4f8e-8a11-0d9c2b7e4f61"),
            "A stop without artworks" to whole.replace(stops, stops.substringBefore("\"artworks\": [") + "\"artworks\": []}"),
        )
        wrong.forEach { (problem, body) ->
            assertFalse(problem, body == whole)
            cloud.enqueue(MockResponse(body = body))
            assertEquals(problem, assertThrows(ApiException.InvalidAnswer::class.java) { open(from = null) }.message)
        }
        cloud.enqueue(MockResponse(body = whole.replace(stops, List(11) { stop(it) }.joinToString())))
        assertThrows("more than ten stops", ApiException.InvalidAnswer::class.java) { open(from = null) }
        cloud.enqueue(MockResponse(body = whole.replace(stops, List(10) { stop(it) }.joinToString())))
        assertEquals("ten are fine", 10, open(from = null).value.stops.size)
    }

    @Test
    fun `invented itineraries are always marked`() {
        val realCloud = CloudApi("https://127.0.0.1:1/".toHttpUrl())
        val withRealCloud = ItineraryFinder(realCloud, ::edge)
        first.enqueue(MockResponse(body = list))
        assertFalse(runBlocking { withRealCloud.list(nodes, here) }.mock)
        first.enqueue(MockResponse.Builder().addHeader("X-Mock-Edge", "true").body(list).build())
        assertTrue("a mock edge", runBlocking { withRealCloud.list(nodes, here) }.mock)
        first.enqueue(MockResponse.Builder().addHeader("X-Mock-Edge", "true").body(whole).build())
        assertTrue(runBlocking { withRealCloud.open(ID, nodes.first()) }.mock)
        first.enqueue(MockResponse(body = list))
        assertTrue("a real edge of a mock cloud", list().mock)
    }

    private fun list(nodes: List<EdgeNode> = this.nodes, position: PointDto? = here) = runBlocking { finder().list(nodes, position) }

    private fun open(from: EdgeNode?) = runBlocking { finder().open(ID, from) }

    private fun finder() = ItineraryFinder(CloudApi(cloud.url("/")), ::edge, { node, _ -> failed += node.nodeId })

    private fun edge(node: EdgeNode) = EdgeApi(node.url, token = { "test-token" })

    /** A small stop with one artwork. */
    private fun stop(number: Int): String = whole.substringAfter("\"stops\": [").substringBefore("\"stop_id\": \"museo")
        .substringBeforeLast(",").replace("wd:Q10285", "wd:Q$number")

    private fun fixture(name: String) = File("../../contracts/fixtures/$name.json").readText()

    private companion object {
        const val ID = "6f1c2a9e-3b7d-4c58-9e21-7d4e5f6a8b90"
    }
}
