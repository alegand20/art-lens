package it.artlens.mobile.search

import it.artlens.mobile.catalog.EdgeApi
import it.artlens.mobile.network.ApiException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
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
import java.util.concurrent.TimeUnit

/** `POST /v1/recognize` against the examples of the contract. */
class RecognizeTest {
    private val server = MockWebServer()
    private val request = SearchRequest(Instant.now(), area = null, requestId = "550e8400-e29b-41d4-a716-446655440000")
    private val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 13, 10, 45, 45, 0, 1)

    @Before
    fun start() = server.start()

    @After
    fun stop() = server.close()

    @Test
    fun `photo and metadata are two parts with their own type`() {
        server.enqueue(fixture("recognition_recognized"))
        send()
        val sent = server.takeRequest()
        assertEquals("POST", sent.method)
        assertEquals("/v1/recognize", sent.url.encodedPath)
        assertTrue(sent.headers["Content-Type"]!!.startsWith("multipart/form-data; boundary="))
        val body = sent.body!!.toByteArray().toString(Charsets.ISO_8859_1)
        assertTrue(body.contains("name=\"image\"; filename=\"photo.jpg\"\r\nContent-Type: image/jpeg\r\n"))
        assertTrue(body.contains("\r\n\r\n" + jpeg.toString(Charsets.ISO_8859_1) + "\r\n"))
        assertTrue(body.contains("name=\"metadata\"\r\nContent-Type: application/json\r\n"))
        assertTrue(body.contains("\"request_id\":\"${request.requestId}\""))
    }

    @Test
    fun `after a refused token the photo keeps its request_id`() {
        server.enqueue(fixture("error_unauthorized", 401))
        server.enqueue(fixture("recognition_recognized"))
        val api = EdgeApi(server.url("/"), token = { refresh -> if (refresh) "new" else "old" })
        assertTrue(runBlocking { api.recognize(jpeg, request) }.outcome is SearchAnswer.Recognized)
        repeat(2) {
            val body = server.takeRequest().body!!.toByteArray().toString(Charsets.ISO_8859_1)
            assertTrue(body.contains("\"request_id\":\"${request.requestId}\""))
            assertTrue(body.contains("\r\n\r\n" + jpeg.toString(Charsets.ISO_8859_1) + "\r\n"))
        }
    }

    @Test
    fun `the three outcomes stay different`() {
        server.enqueue(fixture("recognition_recognized"))
        val recognized = send()
        assertEquals("wd:Q10285", (recognized.outcome as SearchAnswer.Recognized).artwork.artworkId)
        assertEquals("edge", recognized.resolvedBy)
        assertFalse(recognized.mock)
        server.enqueue(fixture("recognition_uncertain"))
        val uncertain = send()
        assertEquals("Proposta di esempio", (uncertain.outcome as SearchAnswer.Uncertain).artwork?.name)
        assertEquals("cloud", uncertain.resolvedBy)
        server.enqueue(fixture("recognition_unknown"))
        assertEquals(SearchAnswer.Unknown, send().outcome)
    }

    @Test
    fun `errors are never an unknown artwork`() {
        listOf(
            fixture("error_unauthorized", 401) to ApiException.Unauthorized::class.java,
            MockResponse(code = 400) to ApiException.Refused::class.java,
            MockResponse(code = 413) to ApiException.Refused::class.java,
            MockResponse(code = 429) to ApiException.Unavailable::class.java,
            MockResponse(code = 503, body = "{\"error\":{\"code\":\"unavailable\",\"message\":\"\"}}") to
                ApiException.Unavailable::class.java,
            MockResponse(code = 503, body = "<html></html>") to ApiException.Unavailable::class.java,
            fixture("error_cloud_unavailable", 503) to ApiException.CloudUnreachable::class.java,
            fixture("error_cloud_timeout", 503) to ApiException.StillSearching::class.java,
            fixture("recognition_processing", 202) to ApiException.StillSearching::class.java,
            fixture("recognition_processing") to ApiException.StillSearching::class.java,
            MockResponse(code = 500) to ApiException.InvalidAnswer::class.java,
            MockResponse(code = 502, body = "<html></html>") to ApiException.Unreachable::class.java,
            MockResponse(body = "<html>login</html>") to ApiException.InvalidAnswer::class.java,
        ).forEach { (response, expected) ->
            server.enqueue(response)
            assertThrows(expected) { send() }
        }
    }

    @Test
    fun `wrong answers are refused`() {
        val good = fixtureText("recognition_recognized")
        listOf(
            good.replace(request.requestId, "00000000-0000-4000-8000-000000000000"),
            good.replace("\"verified\"", "\"pending\""),
            good.replace("\"recognized\"", "\"certain\""),
            good.replace("\"resolved_by\": \"edge\"", "\"resolved_by\": null"),
            fixtureText("recognition_unknown").replace("\"unknown\"", "\"recognized\""),
        ).forEach { body ->
            server.enqueue(MockResponse(body = body))
            assertThrows(ApiException.InvalidAnswer::class.java) { send() }
        }
        server.enqueue(MockResponse(body = good))
        val refused = request.copy(excluded = listOf(ArtworkName("wd:Q10285", "Colosseo")))
        assertThrows(ApiException.InvalidAnswer::class.java) { send(refused) }
    }

    @Test
    fun `a slow edge and a closed one are different problems`() {
        val api = EdgeApi(server.url("/"), recognizeTimeout = Duration.ofMillis(300))
        server.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.Stall).build())
        assertThrows(ApiException.TooSlow::class.java) { runBlocking { api.recognize(jpeg, request) } }
        server.close()
        assertThrows(ApiException.Unreachable::class.java) { runBlocking { api.recognize(jpeg, request) } }
    }

    @Test
    fun `cancelling stops waiting at once`() = runBlocking {
        server.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.Stall).build())
        val job = launch(Dispatchers.Default) { EdgeApi(server.url("/")).recognize(jpeg, request) }
        assertTrue(server.takeRequest(5, TimeUnit.SECONDS) != null)
        withTimeout(2_000) { job.cancelAndJoin() }
        assertTrue(job.isCancelled)
    }

    private fun send(request: SearchRequest = this.request) = runBlocking { EdgeApi(server.url("/")).recognize(jpeg, request) }

    private fun fixture(name: String, code: Int = 200) = MockResponse(code = code, body = fixtureText(name))

    private fun fixtureText(name: String) = File("../../contracts/fixtures/$name.json").readText()
}
