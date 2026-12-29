package it.artlens.mobile.catalog

import it.artlens.mobile.network.ApiException
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import java.io.File

class EdgeApiTest {
    private val server = MockWebServer()
    private val position = PointDto(lat = 41.8902, lon = 12.4922)
    private val fixture = File("../../contracts/fixtures/artworks.json").readText()

    @Before
    fun start() = server.start()

    @After
    fun stop() = server.close()

    @Test
    fun `the request follows the contract`() {
        server.enqueue(MockResponse(body = fixture))
        val catalog = call(token = "test-token")
        val request = server.takeRequest()
        assertEquals("/v1/artworks", request.url.encodedPath)
        assertEquals(
            mapOf("lat" to "41.8902", "lon" to "12.4922", "radius_m" to "300", "limit" to "50"),
            request.url.queryParameterNames.associateWith { request.url.queryParameter(it) },
        )
        assertEquals("Bearer test-token", request.headers["Authorization"])
        assertEquals(2, catalog.artworks.size)
    }

    @Test
    fun `without a token there is no authorization header`() {
        server.enqueue(MockResponse(body = fixture))
        call()
        assertNull(server.takeRequest().headers["Authorization"])
    }

    @Test
    fun `a refused token is renewed once and the same request is sent again`() {
        server.enqueue(MockResponse(code = 401))
        server.enqueue(MockResponse(body = fixture))
        val api = EdgeApi(server.url("/"), token = { refresh -> if (refresh) "new" else "old" })
        assertEquals(2, runBlocking { api.nearbyArtworks(position, 300) }.artworks.size)
        val (first, second) = server.takeRequest() to server.takeRequest()
        assertEquals(first.url, second.url)
        assertEquals(listOf("Bearer old"), first.headers.values("Authorization"))
        assertEquals(listOf("Bearer new"), second.headers.values("Authorization"))
    }

    @Test
    fun `a new token refused again is an error, without other attempts`() {
        repeat(3) { server.enqueue(MockResponse(code = 401)) }
        assertThrows(ApiException.Unauthorized::class.java) { call(token = "test-token") }
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `nothing is sent when the token is not available`() {
        val api = EdgeApi(server.url("/"), token = { throw ApiException.NoToken() })
        assertThrows(ApiException.NoToken::class.java) { runBlocking { api.nearbyArtworks(position, 300) } }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `every error has its own meaning`() {
        listOf(
            MockResponse(code = 401) to ApiException.Unauthorized::class.java,
            MockResponse(code = 429) to ApiException.Unavailable::class.java,
            MockResponse(code = 503) to ApiException.Unavailable::class.java,
            MockResponse(code = 404) to ApiException.NotFound::class.java,
            MockResponse(code = 500) to ApiException.InvalidAnswer::class.java,
            MockResponse(code = 502, body = "<html></html>") to ApiException.Unreachable::class.java,
            MockResponse(body = "<html>login</html>") to ApiException.InvalidAnswer::class.java,
            MockResponse(body = "{\"node_id\":\"rome\"}") to ApiException.InvalidAnswer::class.java,
        ).forEach { (response, expected) ->
            server.enqueue(response)
            assertThrows(expected) { call() }
        }
    }

    @Test
    fun `a server that is off is unreachable`() {
        val api = EdgeApi(server.url("/"))
        server.close()
        assertThrows(ApiException.Unreachable::class.java) { runBlocking { api.nearbyArtworks(position, 300) } }
    }

    private fun call(token: String? = null) =
        runBlocking { EdgeApi(server.url("/"), token = { token }).nearbyArtworks(position, 300) }
}
