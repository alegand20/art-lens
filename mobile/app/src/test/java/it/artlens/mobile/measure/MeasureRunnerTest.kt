package it.artlens.mobile.measure

import it.artlens.mobile.catalog.EdgeApi
import it.artlens.mobile.catalog.LocalCatalog
import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.catalog.toLocalCatalog
import it.artlens.mobile.catalog.toRows
import it.artlens.mobile.location.Heading
import it.artlens.mobile.location.SearchArea
import it.artlens.mobile.network.ApiException
import it.artlens.mobile.nodes.CloudApi
import it.artlens.mobile.nodes.EdgeNode
import it.artlens.mobile.photo.PhotoReport
import it.artlens.mobile.photo.PhotoResult
import it.artlens.mobile.photo.RankedArtwork
import it.artlens.mobile.recognition.LocalDecision
import it.artlens.mobile.search.PhotoSearch
import it.artlens.mobile.search.SearchAnswer
import it.artlens.mobile.search.SearchFailure
import it.artlens.mobile.search.SearchRequest
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.nanoseconds

/** A session with an invented edge and an invented cloud. Only the comparison on the phone is replaced. */
class MeasureRunnerTest {
    @get:Rule
    val temporary = TemporaryFolder()
    private val edge = MockWebServer()
    private val cloud = MockWebServer()
    private val calls = CopyOnWriteArrayList<String>()
    private val store by lazy { SessionStore(temporary.root) }

    /** How each server answers now, by path. */
    private var edgePhoto: (String) -> MockResponse = { answer("recognition_recognized", it) }
    private var cloudPhoto: (String) -> MockResponse = { answer("recognition_recognized", it, "cloud") }
    private var cloudOutcome: (String) -> MockResponse = { MockResponse(code = 404, body = NOT_FOUND) }
    private var catalogVersion = 2L

    /** What the phone recognizes alone. */
    private var phoneKnows = emptySet<String>()

    private val area = SearchArea(PointDto(41.8902, 12.4922), 310.0, 10.0, simulated = true)
    private val samples = listOf("T1", "T2", "T3").map { Sample(it, File(it), area, Heading(111.0, 18.0)) }

    @Before
    fun start() {
        edge.dispatcher = server("edge") { request ->
            if (request.url.encodedPath == "/v1/artworks") MockResponse(body = artworks()) else edgePhoto(request.requestId())
        }
        cloud.dispatcher = server("cloud") { request ->
            if (request.method == "GET") cloudOutcome(request.url.pathSegments.last()) else cloudPhoto(request.requestId())
        }
        edge.start()
        cloud.start()
    }

    @After
    fun stop() = listOf(edge, cloud).forEach { it.close() }

    private fun server(name: String, answer: (RecordedRequest) -> MockResponse) = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            calls += "$name ${request.method} ${request.url.encodedPath.substringBeforeLast("/recognitions/").substringAfterLast('/')}"
            return answer(request)
        }
    }

    private fun RecordedRequest.requestId() = Regex("\"request_id\":\"([^\"]+)\"").find(body!!.utf8())!!.groupValues[1]

    private fun fixture(name: String) = File("../../contracts/fixtures/$name.json").readText()

    private fun answer(name: String, requestId: String, by: String = "edge") = MockResponse(
        body = fixture(name).replace("550e8400-e29b-41d4-a716-446655440000", requestId).replace(Regex("\"resolved_by\": \"\\w+\""), "\"resolved_by\": \"$by\""),
    )

    private fun artworks() = fixture("artworks").replace(Regex("\"catalog_version\": \\d+"), "\"catalog_version\": $catalogVersion")

    /** As [Measures] does, without the photos. It needs the addresses of the servers. */
    private val path by lazy { InventedPath() }

    private inner class InventedPath : PhotoPath {
        val traffic = Traffic(cloud.url("/"))
        val client = OkHttpClient.Builder().eventListener(traffic).build()
        val node = EdgeNode("rome", area.center, 1_000.0, edge.url("/"))
        val search = PhotoSearch(
            CloudApi(cloud.url("/"), client), { EdgeApi(it.url, client) },
            busyWaits = listOf(1.milliseconds), outcomeWaits = listOf(1, 1).map { it.milliseconds }, cloudAfterEdge = false,
        )
        var nodes = listOf(node)
        val requests = mutableListOf<SearchRequest>()

        override suspend fun catalog(area: SearchArea): LocalCatalog =
            EdgeApi(node.url, client).nearbyArtworks(area.center, 310).toRows(Instant.now()).toLocalCatalog()

        override suspend fun catalogVersion() = if (nodes.isEmpty()) null else catalog(area).catalogVersion

        override suspend fun compare(sample: Sample, catalog: LocalCatalog?, capturedAt: Instant): PhotoResult {
            val decision = if (sample.id in phoneKnows) LocalDecision.Recognized("wd:Q10285") else LocalDecision.AskEdge(LocalDecision.Reason.WEAK_MATCH)
            val ranking = listOf(RankedArtwork("wd:Q10285", "Colosseo", 0.8f), RankedArtwork("wd:Q1", "Altro", 0.4f))
            val report = PhotoReport(ranking, decision, 30.milliseconds, 200.milliseconds, 0.05.milliseconds)
            return PhotoResult(1, null, report = report, request = SearchRequest(capturedAt, sample.area, listOf("wd:Q10285"), heading = sample.heading))
        }

        override suspend fun search(sample: Sample, request: SearchRequest, resumed: SearchFailure?): SearchAnswer {
            requests += request
            return if (resumed != null) search.resume(resumed, request) else search.search(nodes, request) { ByteArray(1_000) }
        }
    }

    private fun session(configuration: Configuration, id: String = configuration.label): MeasureSession {
        if (configuration == Configuration.CLOUD_ONLY) path.nodes = emptyList()
        val version = if (configuration.needsNode) catalogVersion else null
        return store.create(SessionStart(id, configuration, "1.1.0", "id", "2027-01-02T10:00:00Z", "1", "test", "user", "rome", null, version, mock = true))
    }

    private fun run(session: MeasureSession, pause: () -> Boolean = { false }): MeasureSession {
        val runner = MeasureRunner(path, path.traffic, { "wifi" }, { System.nanoTime().nanoseconds }, { old, event -> store.add(old, event) })
        runBlocking { runner.run(session, samples, pause) }
        return saved(session)
    }

    /** As after a restart of the app. */
    private fun saved(session: MeasureSession) = store.read().single { it.start.id == session.start.id }

    private fun stopsWith(session: MeasureSession): ApiException =
        assertThrows(MeasureStopped::class.java) { run(session) }.problem

    @Test
    fun `phone-only never sends a photo`() {
        phoneKnows = setOf("T1")
        val session = run(session(Configuration.PHONE_ONLY))
        assertEquals(listOf("recognized", "not_sent", "not_sent"), session.rows.map { it.status })
        assertEquals(listOf("mobile", null, null), session.rows.map { it.resolvedBy })
        assertEquals("only the catalogue, for every photo and at the end", setOf("edge GET artworks"), calls.toSet())
        assertEquals(4, calls.size)
        assertEquals(2L, session.closed!!.catalogVersion)
        assertFalse(session.catalogChanged)
    }

    @Test
    fun `the chosen configuration asks the edge only when the phone is not sure`() {
        phoneKnows = setOf("T2")
        val session = run(session(Configuration.DINOV2_MEGALOC))
        assertEquals(listOf("edge", "mobile", "edge"), session.rows.map { it.resolvedBy })
        assertEquals(2, calls.count { it == "edge POST recognize" })
        assertEquals(0, calls.count { it.startsWith("cloud") })
        val (sent, local) = session.rows
        assertEquals("the edge says its time", 180.0, sent.edgeMs!!, 0.0)
        assertTrue("the photo and the metadata", sent.traffic!!.edgeUp > 1_000)
        assertEquals("the answer", answer("recognition_recognized", sent.requestId).let { it.body!!.contentLength }, sent.traffic!!.edgeDown)
        assertEquals("the catalogue is counted apart", artworks().encodeToByteArray().size.toLong(), sent.catalogBytes)
        assertEquals(TrafficTotals(), local.traffic)
        assertEquals("every line has its request_id", 3, session.rows.map { it.requestId }.toSet().size)
        assertEquals("the one in the line is the one sent", listOf(sent.requestId, session.rows[2].requestId), path.requests.map { it.requestId })
    }

    @Test
    fun `with SIFT the phone neither compares nor suggests, and sends position and direction`() {
        phoneKnows = setOf("T1", "T2", "T3")
        val session = run(session(Configuration.SIFT))
        assertEquals(listOf("edge", "edge", "edge"), session.rows.map { it.resolvedBy })
        assertNull(session.rows.first().phoneOutcome)
        val sent = path.requests.first().toMetadata()
        assertEquals(41.8902, sent.location!!.lat, 0.0)
        assertEquals(111.0, sent.headingDeg!!, 0.0)
        assertEquals(emptyList<String>(), sent.candidateIds)
    }

    @Test
    fun `cloud-only never calls the edge`() {
        val session = run(session(Configuration.CLOUD_ONLY))
        assertEquals(listOf("cloud", "cloud", "cloud"), session.rows.map { it.resolvedBy })
        assertEquals(List(3) { "cloud POST recognize" }, calls.toList())
        assertTrue(session.rows.first().traffic!!.cloudUp > 1_000)
        assertFalse(session.catalogChanged)
    }

    @Test
    fun `an edge that does not work stops the session and the photo never goes to the cloud`() {
        val problems = listOf(MockResponse(code = 502), MockResponse(code = 429), MockResponse(code = 500), MockResponse(body = "<html></html>"), cloudUnavailable())
        problems.forEachIndexed { index, problem ->
            val session = session(Configuration.DINOV2_MEGALOC, "session-$index")
            edgePhoto = { if (path.requests.size % 2 == 0) problem else answer("recognition_unknown", it) }
            path.requests.clear()
            stopsWith(session)
            val stopped = saved(session)
            assertEquals("the first photo is done", listOf("unknown"), stopped.rows.map { it.status })
            assertEquals("T2", stopped.pending!!.sampleId)
        }
        assertEquals(0, calls.count { it.startsWith("cloud") })
    }

    @Test
    fun `after a stop the session goes on from the same photo with the same request_id`() {
        edgePhoto = { MockResponse(code = 502) }
        val session = session(Configuration.DINOV2_MEGALOC)
        assertTrue(stopsWith(session) is ApiException.Unreachable)
        val pending = saved(session).pending!!
        edgePhoto = { answer("recognition_recognized", it) }
        val finished = run(saved(session))
        assertEquals(listOf("T1", "T2", "T3"), finished.rows.map { it.sampleId })
        val first = finished.rows.first()
        assertEquals(pending.requestId, first.requestId)
        assertEquals(2, first.attempts)
        assertFalse("it was sent again, so its times are good", first.recovered)
        assertTrue(first.totalMs != null)
        assertEquals(1, finished.rows[1].attempts)
        assertEquals("the cloud is asked first", 1, calls.count { it == "cloud GET v1" })
    }

    @Test
    fun `an outcome that the cloud already has is not paid again`() {
        cloudPhoto = { MockResponse(code = 500) }
        val session = session(Configuration.CLOUD_ONLY)
        stopsWith(session)
        cloudOutcome = { answer("recognition_recognized", it, "cloud") }
        cloudPhoto = { answer("recognition_recognized", it, "cloud") }
        calls.clear()
        val first = run(saved(session)).rows.first()
        assertEquals("the first photo is not sent again", 2, calls.count { it == "cloud POST recognize" })
        assertTrue(first.recovered)
        assertEquals("recognized", first.status)
        assertNull("nobody measured it", first.totalMs)
        assertNull(first.traffic)
    }

    @Test
    fun `a search that failed in the cloud is sent again, one that goes on is not`() {
        cloudPhoto = { MockResponse(code = 503) }
        val session = session(Configuration.CLOUD_ONLY)
        stopsWith(session)
        cloudOutcome = { MockResponse(code = 202, body = fixture("recognition_processing").replace("550e8400-e29b-41d4-a716-446655440000", it)) }
        calls.clear()
        assertTrue(stopsWith(saved(session)) is ApiException.StillSearching)
        assertEquals(0, calls.count { it == "cloud POST recognize" })
        cloudOutcome = { MockResponse(code = 503) }
        cloudPhoto = { answer("recognition_unknown", it, "cloud") }
        assertEquals(listOf("unknown", "unknown", "unknown"), run(saved(session)).rows.map { it.status })
    }

    @Test
    fun `a slow cloud is asked for the outcome and the questions are counted`() {
        edgePhoto = { MockResponse(code = 503, body = fixture("error_cloud_timeout")) }
        cloudOutcome = { answer("recognition_recognized", it, "cloud") }
        val row = run(session(Configuration.DINOV2_MEGALOC)).rows.first()
        assertEquals("cloud", row.resolvedBy)
        assertEquals(1, row.traffic!!.polls)
        assertEquals(0L, row.traffic!!.cloudUp)
        assertTrue(row.traffic!!.cloudDown > 0)
    }

    @Test
    fun `a refused photo is an error and the others go on`() {
        edgePhoto = { if (path.requests.size == 1) MockResponse(code = 413) else answer("recognition_uncertain", it) }
        val rows = run(session(Configuration.SIFT)).rows
        assertEquals(listOf("error", "uncertain", "uncertain"), rows.map { it.status })
        assertNull(rows.first().artworkId)
    }

    @Test
    fun `a pause waits for the end of the photo`() {
        val session = session(Configuration.SIFT)
        val paused = run(session, pause = { path.requests.size == 1 })
        assertEquals(1, paused.rows.size)
        assertNull(paused.pending)
        assertNull(paused.closed)
        assertEquals(3, run(paused).rows.size)
    }

    @Test
    fun `a photo skipped by hand is never unknown`() {
        edgePhoto = { MockResponse(code = 502) }
        val session = session(Configuration.DINOV2_MEGALOC)
        val problem = stopsWith(session)
        val stopped = saved(session)
        assertEquals("error", stopped.skipped(samples.first(), problem)!!.status)
        assertEquals("timeout", stopped.skipped(samples.first(), ApiException.StillSearching())!!.status)
        assertNull("only the photo where it stopped", stopped.skipped(samples.last(), problem))
    }

    @Test
    fun `only the photos with an error are done again, as new requests`() {
        edgePhoto = { if (path.requests.size == 2) MockResponse(code = 413) else answer("recognition_unknown", it) }
        val first = run(session(Configuration.SIFT))
        assertEquals(listOf("unknown", "error", "unknown"), first.rows.map { it.status })
        assertEquals(listOf("T2"), first.failed.map { it.sampleId })
        store.add(first, MeasureEvent.Reopened("2027-01-02T11:00:00Z"))
        edgePhoto = { answer("recognition_recognized", it) }
        path.requests.clear()
        val again = run(saved(first))
        assertEquals("the other photos are not sent", 1, path.requests.size)
        assertEquals(first.rows - first.failed.toSet(), again.rows.dropLast(1))
        val redone = again.rows.last()
        assertEquals("T2", redone.sampleId)
        assertEquals("recognized", redone.status)
        assertTrue("it is measured from the beginning", redone.totalMs != null && !redone.recovered && redone.attempts == 1)
        assertNotEquals(first.failed.single().requestId, redone.requestId)
        assertEquals(first.failed, again.replaced)
        assertTrue(again.closed != null && again.failed.isEmpty())
    }

    @Test
    fun `a photo that fails again after the redo stops the session and goes on later`() {
        edgePhoto = { if (path.requests.size == 1) MockResponse(code = 413) else answer("recognition_unknown", it) }
        val first = run(session(Configuration.SIFT))
        store.add(first, MeasureEvent.Reopened("2027-01-02T11:00:00Z"))
        edgePhoto = { cloudUnavailable() }
        stopsWith(saved(first))
        val stopped = saved(first)
        assertNull(stopped.closed)
        assertEquals("T1", stopped.pending!!.sampleId)
        edgePhoto = { answer("recognition_recognized", it) }
        val again = run(stopped)
        assertEquals(setOf("T1", "T2", "T3"), again.rows.map { it.sampleId }.toSet())
        assertEquals(3, again.rows.size)
        assertEquals(2, again.rows.last().attempts)
    }

    @Test
    fun `a new catalogue during the session is declared`() {
        edgePhoto = {
            catalogVersion = 3
            answer("recognition_recognized", it)
        }
        val session = run(session(Configuration.DINOV2_MEGALOC))
        assertTrue(session.catalogChanged)
        assertEquals(listOf(2L, 3L, 3L), session.rows.map { it.catalogVersion })
        assertNotEquals(session.start.catalogVersion, session.closed!!.catalogVersion)
    }

    private fun cloudUnavailable() = MockResponse(code = 503, body = fixture("error_cloud_unavailable"))

    private companion object {
        const val NOT_FOUND = """{"error":{"code":"not_found","message":""}}"""
    }
}
