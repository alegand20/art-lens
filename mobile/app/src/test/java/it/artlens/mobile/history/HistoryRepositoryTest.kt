package it.artlens.mobile.history

import it.artlens.mobile.catalog.ArtworkCardDto
import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.location.SearchArea
import it.artlens.mobile.network.ApiException
import it.artlens.mobile.network.contractJson
import it.artlens.mobile.nodes.CloudApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.time.Instant
import java.util.concurrent.TimeUnit

/** Saving, sending and receiving the history, with an invented cloud and the examples of the contract. */
class HistoryRepositoryTest {
    private val cloud = MockWebServer()
    private val dao = FakeHistoryDao()
    private var signedIn = ALICE
    private val history = HistoryRepository(dao) { userId ->
        CloudApi(cloud.url("/"), token = userToken(userId, { signedIn }, { "token-of-$signedIn" }))
    }
    private val fixture = File("../../contracts/fixtures/history_entry.json").readText()
    private val entry = contractJson.decodeFromString<HistoryEntryDto>(fixture)
    private val card = entry.artwork
    private val here = SearchArea(PointDto(41.8902, 12.4922), radiusM = 310.0, errorM = 10.0, simulated = false)

    @Before
    fun start() = cloud.start()

    @After
    fun stop() = cloud.close()

    @Test
    fun `the request is the example of the contract`() = runBlocking {
        history.save(ALICE, note("a").copy(card = card), Instant.parse("2026-12-27T10:00:05.900Z"))
        cloud.enqueue(MockResponse(code = 204))
        history.send(ALICE)
        val sent = cloud.takeRequest()
        assertEquals("PUT", sent.method)
        assertEquals("/v1/history/a", sent.url.encodedPath)
        assertEquals("Bearer token-of-alice", sent.headers["Authorization"])
        assertEquals(Json.parseToJsonElement(fixture), Json.parseToJsonElement(sent.body!!.utf8()))
        assertEquals(listOf("a" to HistoryState.SENT), states())
        history.send(ALICE)
        assertEquals("nothing is sent twice", 1, cloud.requestCount)
    }

    @Test
    fun `an artwork marked by hand is sent as in the example of the contract, a photo as before`() {
        val example = File("../../contracts/fixtures/history_entry_itinerary.json").readText()
        val marked = contractJson.decodeFromString<HistoryEntryDto>(example)
        assertEquals(Json.parseToJsonElement(example), Json.parseToJsonElement(marked.toRequestJson()))
        assertTrue("a cloud of version 1.3 accepts it", "origin" !in entry.toRequestJson() && "itinerary_id" !in entry.toRequestJson())
    }

    @Test
    fun `after an update an artwork marked by hand is still marked by hand`() {
        cloud.enqueue(MockResponse(body = File("../../contracts/fixtures/history_page_itinerary.json").readText()))
        runBlocking { history.refresh(ALICE) }
        val (marked, photos) = visible().map { it.entry }.partition { it.markedByHand }
        assertEquals("6f1c2a9e-3b7d-4c58-9e21-7d4e5f6a8b90", marked.single().itineraryId)
        assertEquals(listOf<String?>(null), photos.map { it.itineraryId })
    }

    @Test
    fun `it is a visit only in front of the artwork`() {
        assertEquals("on_site", mode(here))
        assertEquals("picture", "image_only", mode(null))
        assertEquals("fake position", "image_only", mode(here.copy(simulated = true)))
        assertEquals("another city", "image_only", mode(here.copy(center = PointDto(45.4642, 9.19))))
        assertEquals("unknown place of the artwork", "on_site", mode(here, card.copy(location = null)))
    }

    @Test
    fun `without network nothing is lost and it is sent later`() {
        save("a")
        cloud.enqueue(MockResponse(code = 503))
        assertThrows(ApiException.Unavailable::class.java) { send() }
        assertEquals(listOf("a" to HistoryState.TO_SEND), states())
        cloud.enqueue(MockResponse(code = 204))
        send()
        assertEquals(listOf("a" to HistoryState.SENT), states())
    }

    @Test
    fun `the real answer replaces the proposal`() {
        runBlocking { history.save(ALICE, note("a").copy(confirmed = false)) }
        assertEquals("uncertain", visible().single().entry.status)
        save("a")
        assertEquals("recognized", visible().single().entry.status)
        cloud.enqueue(MockResponse(code = 204))
        send()
        assertEquals("only the last one is sent", 1, cloud.requestCount)
    }

    @Test
    fun `a removed entry disappears at once and then also from the cloud`() {
        save("a")
        remove("a")
        assertTrue(visible().isEmpty())
        cloud.enqueue(MockResponse(code = 503))
        assertThrows(ApiException.Unavailable::class.java) { send() }
        assertEquals(listOf("a" to HistoryState.TO_REMOVE), states())
        cloud.enqueue(MockResponse(code = 204))
        send()
        assertEquals(listOf("DELETE", "DELETE"), List(2) { cloud.takeRequest().method })
        assertTrue(dao.rows.value.isEmpty())
        remove("never saved")
        send()
        assertEquals(2, cloud.requestCount)
    }

    @Test
    fun `the whole history disappears at once and then also from the cloud`() {
        listOf("a", "b", "c").forEach(::save)
        cloud.enqueue(MockResponse(code = 204))
        cloud.enqueue(MockResponse(code = 400))
        cloud.enqueue(MockResponse(code = 503))
        assertThrows(ApiException.Unavailable::class.java) { send() }
        removeAll()
        assertTrue("sent, refused and still to be sent", visible().isEmpty())
        cloud.enqueue(MockResponse(code = 204))
        cloud.enqueue(MockResponse(code = 503))
        assertThrows(ApiException.Unavailable::class.java) { send() }
        assertEquals("the others are not lost", 2, dao.rows.value.size)
        repeat(2) { cloud.enqueue(MockResponse(code = 204)) }
        send()
        assertTrue(dao.rows.value.isEmpty())
        save("d")
        assertEquals("a new artwork is saved as usual", listOf("d"), visible().map { it.requestId })
    }

    @Test
    fun `the history of another user of the phone is not touched`() {
        save("a")
        runBlocking { history.removeAll(BOB) }
        assertEquals(listOf("a" to HistoryState.TO_SEND), states())
    }

    @Test
    fun `an entry removed while it is being sent is removed from the cloud too`() = runBlocking {
        save("a")
        cloud.enqueue(MockResponse.Builder().code(204).headersDelay(300, TimeUnit.MILLISECONDS).build())
        val sending = async { history.send(ALICE) }
        while (cloud.requestCount == 0) delay(5)
        history.remove(ALICE, "a")
        sending.await()
        assertEquals(listOf("a" to HistoryState.TO_REMOVE), states())
        cloud.enqueue(MockResponse(code = 204))
        history.send(ALICE)
        assertTrue(dao.rows.value.isEmpty())
    }

    @Test
    fun `a refused entry stays on the phone and does not block the others`() {
        save("a")
        save("b")
        cloud.enqueue(MockResponse(code = 400))
        cloud.enqueue(MockResponse(code = 204))
        send()
        assertEquals(listOf("a" to HistoryState.REFUSED, "b" to HistoryState.SENT), states())
        cloud.enqueue(page())
        runBlocking { history.refresh(ALICE) }
        assertEquals("it is not sent again", 3, cloud.requestCount)
        assertEquals("only what was removed elsewhere disappears", listOf("a" to HistoryState.REFUSED), states())
    }

    @Test
    fun `the page of the contract is read`() {
        cloud.enqueue(MockResponse(body = File("../../contracts/fixtures/history_page.json").readText()))
        runBlocking { history.refresh(ALICE) }
        assertEquals("Colosseo (esempio)", visible().single().entry.artwork.name)
        assertEquals(listOf(HistoryState.SENT), states().map { it.second })
    }

    @Test
    fun `all the pages are read`() {
        cloud.enqueue(page("a", next = "x=/1"))
        cloud.enqueue(page("b"))
        runBlocking { history.refresh(ALICE) }
        assertEquals(setOf("a", "b"), visible().map { it.requestId }.toSet())
        cloud.takeRequest()
        assertEquals("x=/1", cloud.takeRequest().url.queryParameter("cursor"))
    }

    @Test
    fun `an error in the middle leaves everything as it was`() {
        save("a")
        cloud.enqueue(MockResponse(code = 204))
        cloud.enqueue(page("b", next = "x"))
        cloud.enqueue(MockResponse(code = 503))
        assertThrows(ApiException.Unavailable::class.java) { runBlocking { history.refresh(ALICE) } }
        assertEquals(listOf("a"), visible().map { it.requestId })
        cloud.enqueue(MockResponse(body = "{\"items\":[{}],\"next_cursor\":null}"))
        assertThrows(ApiException.InvalidAnswer::class.java) { runBlocking { history.refresh(ALICE) } }
        assertEquals(listOf("a"), visible().map { it.requestId })
    }

    @Test
    fun `what changes during the update is not overwritten`() = runBlocking {
        cloud.enqueue(page("a"))
        history.refresh(ALICE)
        cloud.enqueue(page("a").newBuilder().headersDelay(300, TimeUnit.MILLISECONDS).build())
        val refreshing = async { history.refresh(ALICE) }
        while (cloud.requestCount < 2) delay(5)
        history.remove(ALICE, "a")
        history.save(ALICE, note("new"))
        refreshing.await()
        assertEquals(listOf("new"), visible().map { it.requestId })
        assertEquals(setOf("a" to HistoryState.TO_REMOVE, "new" to HistoryState.TO_SEND), states().toSet())
    }

    @Test
    fun `invented answers never reach a real cloud`() {
        // Nothing listens there: a request would fail.
        val real = HistoryRepository(dao) { CloudApi("https://127.0.0.1:1/".toHttpUrl()) }
        runBlocking {
            real.save(ALICE, note("a").copy(mock = true))
            real.send(ALICE)
            assertEquals(listOf("a" to HistoryState.TO_SEND), states())
            real.remove(ALICE, "a")
            real.send(ALICE)
        }
        assertTrue(dao.rows.value.isEmpty())
    }

    @Test
    fun `every user has their own history`() {
        save("a")
        assertTrue(runBlocking { history.observe(BOB).first() }.isEmpty())
        signedIn = BOB
        assertThrows("the entries of Alice are not sent with the token of Bob", ApiException.NoToken::class.java) { send() }
        assertEquals(0, cloud.requestCount)
        assertEquals(listOf("a" to HistoryState.TO_SEND), states())
    }

    @Test
    fun `a user who changes while the token arrives gives no token`() {
        val token = userToken(ALICE, { signedIn }, { signedIn = BOB; "token-of-bob" })
        assertThrows(ApiException.NoToken::class.java) { runBlocking { token(false) } }
    }

    private fun note(id: String, area: SearchArea? = here, card: ArtworkCardDto = this.card) =
        HistoryNote(id, card, confirmed = true, "mobile", area, mock = false)

    private fun mode(area: SearchArea?, card: ArtworkCardDto = this.card) =
        contractJson.decodeFromString<HistoryEntryDto>(note("x", area, card).toRow(ALICE, Instant.now()).entry).mode

    private fun save(id: String) = runBlocking { history.save(ALICE, note(id)) }

    private fun remove(id: String) = runBlocking { history.remove(ALICE, id) }

    private fun removeAll() = runBlocking { history.removeAll(ALICE) }

    private fun send() = runBlocking { history.send(ALICE) }

    private fun visible() = runBlocking { history.observe(ALICE).first() }

    private fun states() = dao.rows.value.map { it.requestId to it.state }.sortedBy { it.first }

    private fun page(vararg ids: String, next: String? = null): MockResponse {
        val items = ids.joinToString { "{\"request_id\":\"$it\"," + fixture.trim().removePrefix("{") }
        return MockResponse(body = "{\"items\":[$items],\"next_cursor\":${next?.let { "\"$it\"" }}}")
    }

    private companion object {
        const val ALICE = "alice"
        const val BOB = "bob"
    }
}
