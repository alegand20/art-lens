package it.artlens.mobile.nodes

import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.network.ApiException
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** `GET /v1/nodes` against the example of the contract, and the choice of the edge. */
class NodeDirectoryTest {
    private val server = MockWebServer()
    private val dao = FakeNodeDao()
    private var time = Duration.ZERO
    private val directory by lazy { newDirectory() }
    private val rome = PointDto(41.89027, 12.49226)
    private val milan = PointDto(45.4642, 9.19)
    private val fixture = File("../../contracts/fixtures/nodes_sorted.json").readText()

    @Before
    fun start() = server.start()

    @After
    fun stop() = server.close()

    @Test
    fun `the cloud receives only a rounded position`() {
        update()
        val request = server.takeRequest()
        assertEquals("/v1/nodes", request.url.encodedPath)
        assertEquals("41.890", request.url.queryParameter("lat"))
        assertEquals("12.492", request.url.queryParameter("lon"))
        assertEquals("Bearer test-token", request.headers["Authorization"])
    }

    @Test
    fun `the nodes that cover the position keep the order of the cloud`() {
        update()
        val choice = around(rome)
        assertTrue(choice.covering)
        assertEquals(listOf("rome", "rome-2"), choice.ids)
        assertEquals("https://edge-rome.example.org/", choice.nodes.first().url.toString())
    }

    @Test
    fun `when no node covers the position only the closest one is used`() {
        update(milan)
        val choice = around(milan)
        assertFalse(choice.covering)
        assertEquals(listOf("rome"), choice.ids)
    }

    @Test
    fun `without the cloud the saved list is used, also after a restart`() {
        update()
        server.enqueue(MockResponse(code = 503))
        val restarted = newDirectory()
        assertThrows(ApiException.Unavailable::class.java) { runBlocking { restarted.update(rome) } }
        assertEquals(listOf("rome", "rome-2"), runBlocking { restarted.around(rome) }.ids)
    }

    @Test
    fun `a wrong answer does not change the saved list`() {
        update()
        listOf("<html>login</html>", "{}", fixture.replace("base_url", "address")).forEach { body ->
            server.enqueue(MockResponse(body = body))
            assertThrows(ApiException.InvalidAnswer::class.java) { runBlocking { directory.update(rome, force = true) } }
        }
        assertEquals(listOf("rome", "rome-2"), around(rome).ids)
    }

    @Test
    fun `an empty list is valid and there is nothing to use`() {
        update()
        server.enqueue(MockResponse(body = "{\"nodes\":[]}"))
        runBlocking { directory.update(rome, force = true) }
        assertEquals(emptyList<String>(), around(rome).ids)
    }

    @Test
    fun `disabled, repeated and wrong nodes are skipped`() {
        update(body = fixture.replaceFirst("https://edge-rome.example.org", "not an address"))
        assertEquals(listOf("rome-2"), around(rome).ids)
        server.enqueue(MockResponse(body = fixture.replaceFirst("\"enabled\": true", "\"enabled\": false").replace("new-york", "rome-2")))
        runBlocking { directory.update(rome, force = true) }
        assertEquals(listOf("rome-2"), around(rome).ids)
    }

    @Test
    fun `the cloud is asked again only when needed`() {
        update()
        repeat(4) { server.enqueue(MockResponse(body = fixture)) }
        runBlocking {
            directory.update(PointDto(rome.lat + 0.002, rome.lon))
            assertEquals("close and recent", 1, server.requestCount)
            directory.update(milan)
            assertEquals("far", 2, server.requestCount)
            time += 11.minutes
            directory.update(milan)
            assertEquals("old", 3, server.requestCount)
            directory.update(milan, force = true)
            assertEquals("asked by the user", 4, server.requestCount)
            directory.unreachable(directory.around(milan).nodes.first())
            directory.update(milan)
            assertEquals("a node is off", 5, server.requestCount)
        }
    }

    @Test
    fun `a node that is off is tried after the others for one minute`() {
        update()
        directory.unreachable(around(rome).nodes.first())
        assertEquals(listOf("rome-2", "rome"), around(rome).ids)
        time += 61.seconds
        assertEquals(listOf("rome", "rome-2"), around(rome).ids)
    }

    @Test
    fun `without a position the last used node goes before the others of its area`() {
        update()
        assertEquals(listOf("rome-2", "rome"), withoutPosition("rome-2"))
        assertEquals(listOf("new-york"), withoutPosition("new-york"))
        assertEquals(emptyList<String>(), withoutPosition("paris"))
        assertEquals(emptyList<String>(), withoutPosition(null))
    }

    @Test
    fun `without a position a node that is off is tried after the others`() {
        update()
        directory.unreachable(around(rome).nodes.first())
        assertEquals(listOf("rome-2", "rome"), withoutPosition("rome"))
        time += 61.seconds
        assertEquals(listOf("rome", "rome-2"), withoutPosition("rome"))
    }

    @Test
    fun `an address written by the user goes before the others, also in another area`() {
        directory.manual = manualNode("https://edge.example.org/".toHttpUrl())
        assertEquals("no list yet", listOf("edge.example.org"), around(rome).ids)
        update()
        assertEquals(listOf("edge.example.org", "rome", "rome-2"), around(rome).ids)
        assertEquals(listOf("edge.example.org", "rome"), around(milan).ids)
        assertFalse("the ones of the cloud are far", around(milan).covering)
        assertEquals(listOf("edge.example.org", "rome-2", "rome"), withoutPosition("rome-2"))
        directory.manual = null
        assertEquals(listOf("rome", "rome-2"), around(rome).ids)
    }

    @Test
    fun `an address that the cloud has too is tried only once`() {
        update()
        directory.manual = manualNode(around(rome).nodes.last().url)
        assertEquals(listOf("edge-rome-2.example.org", "rome"), around(rome).ids)
    }

    @Test
    fun `when the address of the user is off the others go first`() {
        update()
        val manual = manualNode("https://edge.example.org/".toHttpUrl())
        directory.manual = manual
        directory.unreachable(manual)
        assertEquals(listOf("rome", "rome-2", "edge.example.org"), around(rome).ids)
        runBlocking { directory.update(rome) }
        assertEquals("the cloud does not know it", 1, server.requestCount)
    }

    private fun withoutPosition(lastUsed: String?) = runBlocking { directory.withoutPosition(lastUsed) }.map { it.nodeId }

    private val NodeChoice.ids get() = nodes.map { it.nodeId }

    private fun newDirectory() = NodeDirectory(CloudApi(server.url("/"), token = { "test-token" }), dao, now = { time })

    private fun update(position: PointDto = rome, body: String = fixture) {
        server.enqueue(MockResponse(body = body))
        runBlocking { directory.update(position) }
    }

    private fun around(position: PointDto) = runBlocking { directory.around(position) }
}

private class FakeNodeDao : NodeDao {
    private var nodes = emptyList<NodeEntity>()

    override suspend fun read() = nodes.sortedBy { it.sortOrder }

    override suspend fun deleteAll() {
        nodes = emptyList()
    }

    override suspend fun insert(nodes: List<NodeEntity>) {
        this.nodes += nodes
    }
}
