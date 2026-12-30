package it.artlens.mobile.nearby

import it.artlens.mobile.catalog.EdgeApi
import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.location.SearchArea
import it.artlens.mobile.nodes.EdgeNode
import kotlinx.coroutines.runBlocking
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
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** When the artworks of the map are asked, and to whom. */
class MapCatalogTest {
    private val first = MockWebServer()
    private val second = MockWebServer()
    private val fixture = File("../../contracts/fixtures/artworks.json").readText()
    private val colosseum = PointDto(41.8902, 12.4922)
    private var time: Duration = 1_000.seconds
    private val catalog = MapCatalog({ EdgeApi(it.url) }, now = { time })
    private val failed = mutableListOf<String>()

    @Before
    fun start() {
        first.start()
        second.start()
    }

    @After
    fun stop() {
        first.close()
        second.close()
    }

    @Test
    fun `it asks for a wide area and keeps no vectors`() {
        first.enqueue(MockResponse(body = fixture))
        val cards = download()!!
        assertEquals(2, cards.cards.size)
        assertTrue(cards.cards.all { it.references.isEmpty() })
        val url = first.takeRequest().url
        assertEquals("2000", url.queryParameter("radius_m"))
        assertEquals("50", url.queryParameter("limit"))
    }

    @Test
    fun `a wider test place is not cut`() {
        first.enqueue(MockResponse(body = fixture))
        download(radiusM = 10_000.0)
        assertEquals("10000", first.takeRequest().url.queryParameter("radius_m"))
    }

    @Test
    fun `it asks again only after a long walk or when it is told to`() {
        assertTrue(catalog.isNeeded(colosseum))
        first.enqueue(MockResponse(body = fixture))
        download()
        assertFalse(catalog.isNeeded(colosseum))
        assertFalse("about 445 m", catalog.isNeeded(colosseum.copy(lat = 41.8942)))
        assertTrue("about 556 m", catalog.isNeeded(colosseum.copy(lat = 41.8952)))
        catalog.forget()
        assertTrue(catalog.isNeeded(colosseum))
    }

    @Test
    fun `when an edge fails the next one is asked`() {
        first.enqueue(MockResponse(code = 503))
        second.enqueue(MockResponse(body = fixture))
        assertEquals(2, download()!!.cards.size)
        assertEquals(listOf("first"), failed)
    }

    @Test
    fun `when all fail it waits before asking again`() {
        first.enqueue(MockResponse(code = 503))
        second.enqueue(MockResponse(code = 503))
        assertNull(download())
        time += 59.seconds
        assertFalse(catalog.isNeeded(colosseum))
        time += 1.seconds
        assertTrue(catalog.isNeeded(colosseum))
    }

    @Test
    fun `invented artworks are marked`() {
        first.enqueue(MockResponse(body = fixture))
        assertFalse(download()!!.isMock)
        first.enqueue(MockResponse(body = fixture.replace(Regex("^\\s*\\{\\s*\"node_id\": \"[^\"]+\""), "{\"node_id\": \"mock-edge\"")))
        assertTrue(download()!!.isMock)
    }

    private fun download(radiusM: Double = 310.0) = runBlocking {
        val nodes = listOf("first" to first, "second" to second)
            .map { (name, server) -> EdgeNode(name, colosseum, radiusM = 10_000.0, server.url("/")) }
        catalog.download(nodes, SearchArea(colosseum, radiusM, errorM = 10.0, simulated = false)) { node, _ -> failed += node.nodeId }
    }
}
