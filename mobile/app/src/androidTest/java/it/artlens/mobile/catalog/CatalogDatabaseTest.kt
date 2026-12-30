package it.artlens.mobile.catalog

import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import it.artlens.mobile.network.ApiException
import it.artlens.mobile.nodes.EdgeNode
import it.artlens.mobile.nodes.NodeEntity
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith

/** Real database in memory, SYNTHETIC rows. */
@RunWith(AndroidJUnit4::class)
class CatalogDatabaseTest {
    private val database = Room.inMemoryDatabaseBuilder(
        InstrumentationRegistry.getInstrumentation().targetContext,
        CatalogDatabase::class.java,
    ).build()
    private val dao = database.catalog()

    @After
    fun close() = database.close()

    @Test
    fun emptyUntilTheFirstDownload() = runBlocking { assertNull(dao.read()) }

    @Test
    fun savedRowsComeBackInTheSameOrder() = runBlocking {
        dao.replace(rows(version = 1, "z", "a"))
        val saved = dao.read()!!
        assertEquals(1L, saved.catalog.catalogVersion)
        assertEquals(312, saved.catalog.totalInRadius)
        assertEquals(listOf("z", "a"), saved.artworks.map { it.artwork.artworkId })
        assertArrayEquals(byteArrayOf(1, 2, 3), saved.artworks.first().references.single().vector)
    }

    @Test
    fun aNewCatalogueRemovesTheOldArtworks() = runBlocking {
        dao.replace(rows(version = 1, "a", "b"))
        dao.replace(rows(version = 2, "b", "c"))
        val saved = dao.read()!!
        assertEquals(2L, saved.catalog.catalogVersion)
        assertEquals(listOf("b", "c"), saved.artworks.map { it.artwork.artworkId })
        assertEquals(2, saved.artworks.sumOf { it.references.size })
    }

    @Test
    fun anErrorWhileSavingLeavesTheOldCatalogue() {
        runBlocking { dao.replace(rows(version = 1, "a")) }
        assertThrows(SQLiteConstraintException::class.java) { runBlocking { dao.replace(rows(version = 2, "b", "b")) } }
        assertEquals(listOf("a"), runBlocking { dao.read()!!.artworks.map { it.artwork.artworkId } })
    }

    @Test
    fun aFailedDownloadLeavesTheOldCatalogue() {
        runBlocking { dao.replace(rows(version = 1, "a")) }
        // Nothing listens on port 1.
        val node = EdgeNode("off", PointDto(0.0, 0.0), radiusM = 1_000.0, "http://localhost:1".toHttpUrl())
        val repository = CatalogRepository(dao) { EdgeApi(it.url) }
        assertThrows(ApiException.Unreachable::class.java) {
            runBlocking { repository.refresh(listOf(node), PointDto(0.0, 0.0), radiusM = 300) }
        }
        assertEquals(1L, runBlocking { dao.read()!!.catalog.catalogVersion })
    }

    @Test
    fun aNewListOfNodesReplacesTheOldOne() = runBlocking {
        val nodes = database.nodes()
        nodes.replace(listOf(node("a", 0), node("b", 1)))
        nodes.replace(listOf(node("c", 1), node("b", 0)))
        assertEquals(listOf("b", "c"), nodes.read().map { it.nodeId })
    }

    private fun node(id: String, order: Int) = NodeEntity(id, order, 0.0, 0.0, 1_000.0, "http://localhost:1")

    private fun rows(version: Long, vararg ids: String) = CatalogRows(
        CatalogEntity("synthetic", version, "synthetic", "2026-12-27T10:00:05Z", totalInRadius = 312),
        ids.mapIndexed { index, id ->
            ArtworkWithReferences(
                ArtworkEntity(id, index, card = "{}"),
                listOf(ReferenceEntity(id, "image", byteArrayOf(1, 2, 3))),
            )
        },
    )
}
