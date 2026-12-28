package it.artlens.mobile.catalog

import it.artlens.mobile.network.ApiException
import it.artlens.mobile.nodes.EdgeNode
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

/** Download of the catalogue when there is more than one edge. */
class CatalogRefreshTest {
    private val first = MockWebServer()
    private val second = MockWebServer()
    private val dao = FakeCatalogDao()
    private val fixture = File("../../contracts/fixtures/artworks.json").readText()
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
    fun `only the preferred node is asked when it answers`() {
        first.enqueue(MockResponse(body = fixture))
        refresh()
        assertEquals(2, dao.saved!!.artworks.size)
        assertEquals(0, second.requestCount)
    }

    @Test
    fun `a node that is busy, broken or wrong leaves the turn to the next one`() {
        listOf(MockResponse(code = 429), MockResponse(code = 503), MockResponse(code = 500), MockResponse(body = "<html></html>"))
            .forEach {
                dao.saved = null
                first.enqueue(it)
                second.enqueue(MockResponse(body = fixture))
                refresh()
                assertEquals(2, dao.saved!!.artworks.size)
            }
        assertEquals(List(4) { "first" }, failed)
    }

    @Test
    fun `a node that is off leaves the turn to the next one`() {
        val nodes = nodes()
        first.close()
        second.enqueue(MockResponse(body = fixture))
        refresh(nodes)
        assertEquals(2, dao.saved!!.artworks.size)
    }

    @Test
    fun `a refused user does not try the other nodes`() {
        first.enqueue(MockResponse(code = 401))
        assertThrows(ApiException.Unauthorized::class.java) { refresh() }
        assertEquals(0, second.requestCount)
    }

    @Test
    fun `when all fail the problem is the one of the preferred node and nothing is saved`() {
        first.enqueue(MockResponse(code = 429))
        second.enqueue(MockResponse(body = "<html></html>"))
        assertThrows(ApiException.Unavailable::class.java) { refresh() }
        assertNull(dao.saved)
        assertEquals(listOf("first", "second"), failed)
    }

    @Test
    fun `without nodes there is nothing to ask`() {
        assertThrows(ApiException.NoNode::class.java) { refresh(emptyList()) }
    }

    private fun nodes() = listOf("first" to first, "second" to second)
        .map { (name, server) -> EdgeNode(name, PointDto(41.9, 12.5), radiusM = 10_000.0, server.url("/")) }

    private fun refresh(nodes: List<EdgeNode> = nodes()) = runBlocking {
        CatalogRepository(dao) { EdgeApi(it.url) }
            .refresh(nodes, PointDto(41.8902, 12.4922), radiusM = 300) { node, _ -> failed += node.nodeId }
    }
}

private class FakeCatalogDao : CatalogDao() {
    var saved: CatalogRows? = null

    override suspend fun read() = saved

    override suspend fun replace(rows: CatalogRows) {
        saved = rows
    }

    override suspend fun readCatalog() = saved?.catalog
    override suspend fun readArtworks() = saved?.artworks.orEmpty()
    override suspend fun deleteCatalog() = error("not used")
    override suspend fun deleteArtworks() = error("not used")
    override suspend fun insertCatalog(catalog: CatalogEntity) = error("not used")
    override suspend fun insertArtworks(artworks: List<ArtworkEntity>) = error("not used")
    override suspend fun insertReferences(references: List<ReferenceEntity>) = error("not used")
}
