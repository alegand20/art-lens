package it.artlens.mobile.search

import it.artlens.mobile.catalog.EdgeApi
import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.network.ApiException
import it.artlens.mobile.nodes.CloudApi
import it.artlens.mobile.nodes.EdgeNode
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.time.Duration
import java.time.Instant
import kotlin.time.Duration.Companion.milliseconds

/** The whole path of a photo with two edges and a cloud, all invented, and the examples of the contract. */
class PhotoSearchTest {
    private val first = MockWebServer()
    private val second = MockWebServer()
    private val cloud = MockWebServer()
    private val request = SearchRequest(Instant.now(), area = null, requestId = "550e8400-e29b-41d4-a716-446655440000")
    private val steps = mutableListOf<SearchStep>()

    private val recognized = fixture("recognition_recognized")
    private val processing = fixture("recognition_processing")
    private val cloudUnavailable = fixture("error_cloud_unavailable", 503)
    private val cloudTimeout = fixture("error_cloud_timeout", 503)
    private val busy = MockResponse(code = 429)
    private val unavailable = MockResponse(code = 503, body = "{\"error\":{\"code\":\"unavailable\",\"message\":\"\"}}")

    @Before
    fun start() = listOf(first, second, cloud).forEach { it.start() }

    @After
    fun stop() = listOf(first, second, cloud).forEach { it.close() }

    @Test
    fun `an outcome of the first edge is final`() {
        listOf("recognition_recognized", "recognition_uncertain", "recognition_unknown").forEach {
            first.enqueue(fixture(it))
            search()
        }
        assertCalls(first = 3, second = 0, cloud = 0)
    }

    @Test
    fun `an answer of the mock cloud is declared also when it comes through a real edge`() {
        assertEquals("the mock cloud is on this computer", "localhost", cloud.url("/").host)
        first.enqueue(recognized)
        assertFalse("the edge answered", search().mock)
        val body = File("../../contracts/fixtures/recognition_recognized.json").readText()
        first.enqueue(MockResponse(body = body.replace("\"resolved_by\": \"edge\"", "\"resolved_by\": \"cloud\"")))
        val passedOn = search()
        assertEquals("cloud", passedOn.resolvedBy)
        assertTrue(passedOn.mock)
        assertCalls(first = 2, second = 0, cloud = 0)
    }

    @Test
    fun `a busy or broken edge leaves the turn to the next one`() {
        listOf(busy, unavailable, MockResponse(code = 500), MockResponse(code = 502), MockResponse(body = "<html></html>")).forEach {
            first.enqueue(it)
            second.enqueue(recognized)
            assertTrue(search().outcome is SearchAnswer.Recognized)
        }
        assertCalls(first = 5, second = 5, cloud = 0)
    }

    @Test
    fun `every attempt has the same photo and the same request_id`() {
        first.enqueue(busy)
        second.enqueue(unavailable)
        cloud.enqueue(recognized)
        search()
        val bodies = listOf(first, second, cloud).map { it.takeRequest().body!!.toByteArray().toString(Charsets.ISO_8859_1) }
        // The separator between the parts changes every time.
        assertEquals(1, bodies.map { it.replace(it.lineSequence().first().trim(), "") }.distinct().size)
        assertTrue(bodies.first().contains(request.requestId))
        assertEquals(listOf(SearchStep.CLOUD), steps)
    }

    @Test
    fun `when the edges are off the cloud is asked`() {
        val nodes = nodes()
        first.close()
        second.close()
        cloud.enqueue(recognized)
        assertTrue(search(nodes).outcome is SearchAnswer.Recognized)
    }

    @Test
    fun `without edges the cloud is asked at once`() {
        cloud.enqueue(fixture("recognition_unknown"))
        assertEquals(SearchAnswer.Unknown, search(emptyList()).outcome)
    }

    @Test
    fun `an edge without cloud does not leave the turn to another edge`() {
        first.enqueue(cloudUnavailable)
        cloud.enqueue(recognized)
        search()
        assertCalls(first = 1, second = 0, cloud = 1)
    }

    @Test
    fun `a slow edge is not followed by another one`() {
        first.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.Stall).build())
        cloud.enqueue(recognized)
        search()
        assertCalls(first = 1, second = 0, cloud = 1)
    }

    @Test
    fun `when the cloud has the photo it is only asked for the outcome`() {
        first.enqueue(cloudTimeout)
        repeat(2) { cloud.enqueue(processing) }
        cloud.enqueue(recognized)
        assertTrue(search().outcome is SearchAnswer.Recognized)
        assertCalls(first = 1, second = 0, cloud = 3)
        repeat(3) {
            val sent = cloud.takeRequest()
            assertEquals("GET", sent.method)
            assertEquals("/v1/recognitions/${request.requestId}", sent.url.encodedPath)
        }
        assertEquals(listOf(SearchStep.WAITING_FOR_CLOUD), steps)
    }

    @Test
    fun `also after a slow answer of the cloud the photo is not sent again`() {
        cloud.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.Stall).build())
        cloud.enqueue(recognized)
        search(emptyList())
        assertEquals(listOf("POST", "GET"), List(2) { cloud.takeRequest().method })
    }

    @Test
    fun `a busy cloud is asked again only twice`() {
        repeat(2) { cloud.enqueue(busy) }
        cloud.enqueue(recognized)
        assertTrue(search(emptyList()).outcome is SearchAnswer.Recognized)
        repeat(3) { cloud.enqueue(busy) }
        val failure = failure(emptyList())
        assertTrue(failure.problem is ApiException.Unavailable)
        assertTrue(failure.nobodySearched)
        assertEquals(6, cloud.requestCount)
    }

    @Test
    fun `a refused user or photo stops the search`() {
        listOf(
            MockResponse(code = 401) to ApiException.Unauthorized::class.java,
            MockResponse(code = 413) to ApiException.Refused::class.java,
        ).forEach { (answer, expected) ->
            first.enqueue(answer)
            val failure = failure()
            assertEquals(expected, failure.problem::class.java)
            assertEquals(SearchStep.EDGE, failure.step)
            assertTrue(failure.nobodySearched)
        }
        assertCalls(first = 2, second = 0, cloud = 0)
    }

    @Test
    fun `it knows if somebody searched before the cloud failed`() {
        first.enqueue(busy)
        second.enqueue(busy)
        cloud.enqueue(unavailable)
        assertTrue(failure().nobodySearched)
        first.enqueue(cloudUnavailable)
        cloud.enqueue(unavailable)
        val searched = failure()
        assertFalse(searched.nobodySearched)
        assertFalse(searched.cloudHasPhoto)
        val nodes = nodes()
        listOf(first, second, cloud).forEach { it.close() }
        assertTrue("offline", failure(nodes).nobodySearched)
    }

    @Test
    fun `a cloud that never finishes keeps the photo, and Riprova only asks for the outcome`() {
        first.enqueue(cloudTimeout)
        repeat(WAITS) { cloud.enqueue(processing) }
        val failure = failure()
        assertTrue(failure.problem is ApiException.StillSearching)
        assertTrue(failure.cloudHasPhoto)
        assertFalse(failure.nobodySearched)
        cloud.enqueue(recognized)
        assertTrue(runBlocking { photoSearch().resume(failure, request) }.outcome is SearchAnswer.Recognized)
        assertCalls(first = 1, second = 0, cloud = WAITS + 1)
        repeat(WAITS + 1) { assertEquals("GET", cloud.takeRequest().method) }
    }

    @Test
    fun `when the cloud does not have the photo any more it can be sent again`() {
        listOf(MockResponse(code = 404), unavailable, MockResponse(code = 500)).forEach {
            first.enqueue(cloudTimeout)
            cloud.enqueue(it)
            val failure = failure()
            assertFalse(failure.cloudHasPhoto)
            assertFalse("the edge searched", failure.nobodySearched)
        }
        assertEquals(3, cloud.requestCount)
    }

    @Test
    fun `a cloud that disappears is not waited for long`() {
        first.enqueue(cloudTimeout)
        val search = photoSearch()
        cloud.close()
        val failure = assertThrows(SearchFailure::class.java) { runBlocking { search.search(nodes(), request, steps::add) { JPEG } } }
        assertTrue(failure.problem is ApiException.Unreachable)
        assertFalse(failure.cloudHasPhoto)
    }

    @Test
    fun `while one photo waits for the cloud the next one can be searched`() = runBlocking {
        val search = photoSearch(outcomeWaits = listOf(60_000.milliseconds))
        first.enqueue(cloudTimeout)
        val waiting = async { search.search(nodes(), request) { JPEG } }
        while (first.requestCount == 0) kotlinx.coroutines.delay(5)
        first.enqueue(recognized)
        withTimeout(5_000) { search.search(nodes(), request) { JPEG } }
        waiting.cancelAndJoin()
        assertEquals("cancelling also stops the waiting", 0, cloud.requestCount)
    }

    private fun assertCalls(first: Int, second: Int, cloud: Int) =
        assertEquals(listOf(first, second, cloud), listOf(this.first, this.second, this.cloud).map { it.requestCount })

    private fun nodes() = listOf("first" to first, "second" to second)
        .map { (name, server) -> EdgeNode(name, PointDto(41.9, 12.5), radiusM = 10_000.0, server.url("/")) }

    private fun photoSearch(outcomeWaits: List<kotlin.time.Duration> = List(WAITS) { 1.milliseconds }) = PhotoSearch(
        CloudApi(cloud.url("/"), recognizeTimeout = TIMEOUT),
        edge = { EdgeApi(it.url, recognizeTimeout = TIMEOUT) },
        busyWaits = List(2) { 1.milliseconds },
        outcomeWaits = outcomeWaits,
    )

    private fun search(nodes: List<EdgeNode> = nodes()) = runBlocking { photoSearch().search(nodes, request, steps::add) { JPEG } }

    private fun failure(nodes: List<EdgeNode> = nodes()): SearchFailure =
        assertThrows(SearchFailure::class.java) { search(nodes) }

    private fun fixture(name: String, code: Int = 200) =
        MockResponse(code = code, body = File("../../contracts/fixtures/$name.json").readText())

    private companion object {
        const val WAITS = 5
        val TIMEOUT: Duration = Duration.ofMillis(500)
        val JPEG = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 13, 10, 45, 45, 0, 1)
    }
}
