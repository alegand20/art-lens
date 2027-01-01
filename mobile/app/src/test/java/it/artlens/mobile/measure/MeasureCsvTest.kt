package it.artlens.mobile.measure

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Files of the sessions and CSV, with invented results. */
class MeasureCsvTest {
    @get:Rule
    val temporary = TemporaryFolder()
    private val store by lazy { SessionStore(temporary.root) }
    private val start = SessionStart(
        "20270102-100000-cloud-only", Configuration.CLOUD_ONLY, "1.1.0", "id", "2027-01-02T10:00:00Z", "1", "Invented phone", "secret-user",
        nodeId = "rome", nodeUrl = "https://private.example", catalogVersion = 2, mock = true,
    )
    private val row = MeasureRow(
        "T1", "r1", "2027-01-02T10:00:01Z", "on_site", "recognized", "wd:Q1", "Fontana \"bella\", a Roma",
        totalMs = 1234.5678, compareMs = 0.05, traffic = TrafficTotals(edgeUp = 10, polls = 2),
    )

    @Test
    fun `a line can be read by its column, whatever is in the name`() {
        val session = store.add(store.create(start), MeasureEvent.Finished(row))
        val (header, line) = parseCsv(listOf(session).toCsv())
        val cells = header.zip(line).toMap()
        assertEquals(header.size, line.size)
        assertEquals("cloud-only", cells["configuration"])
        assertEquals("Fontana \"bella\", a Roma", cells["artwork_name"])
        assertEquals("1234.568", cells["total_ms"])
        assertEquals("0.050", cells["compare_ms"])
        assertEquals("10", cells["edge_up_bytes"])
        assertEquals("2", cells["polls"])
        assertEquals("not measured is not zero", "", cells["edge_ms"])
        assertEquals("true", cells["mock"])
    }

    @Test
    fun `the address of the edge and the user are not in the CSV`() {
        val csv = listOf(store.add(store.create(start), MeasureEvent.Finished(row))).toCsv()
        assertFalse(csv.contains("private.example"))
        assertFalse(csv.contains("secret-user"))
    }

    @Test
    fun `a photo that was redone has one line, with the problem of the first time`() {
        val failed = row.copy(sampleId = "T2", requestId = "r2", status = "error", error = "skipped by hand")
        val events = listOf(
            MeasureEvent.Finished(row), MeasureEvent.Finished(failed), MeasureEvent.Closed("", 2), MeasureEvent.Reopened(""),
            MeasureEvent.Finished(row.copy(sampleId = "T2", requestId = "r3")), MeasureEvent.Closed("", 2),
        )
        events.fold(store.create(start)) { session, event -> store.add(session, event) }
        val lines = parseCsv(store.read().toCsv())
        val cells = lines.drop(1).map { lines.first().zip(it).toMap() }
        assertEquals(listOf("r1", "r3"), cells.map { it["request_id"] })
        assertEquals(listOf("", "skipped by hand"), cells.map { it["redone_after"] })
    }

    @Test
    fun `a line cut by a sudden stop is forgotten and the session goes on`() {
        val first = store.add(store.create(start), MeasureEvent.Finished(row))
        store.add(first, MeasureEvent.Started("T2", "r2", "2027-01-02T10:00:02Z"))
        val file = temporary.root.listFiles()!!.single()
        file.appendText("{\"type\":\"finished\",\"row\":{\"sampleId\":\"T2")
        val read = store.read().single()
        assertEquals(listOf("T1"), read.rows.map { it.sampleId })
        assertEquals("r2", read.pending!!.requestId)
        store.add(read, MeasureEvent.Finished(row.copy(sampleId = "T2", requestId = "r2")))
        val again = store.read().single()
        assertEquals(listOf(row, row.copy(sampleId = "T2", requestId = "r2")), again.rows)
        assertNull(again.pending)
    }

    @Test
    fun `a file stopped before its first line is ignored`() {
        File(temporary.root, "20270102-100000-cloud-only.jsonl").writeText("{\"id\":")
        assertEquals(emptyList<MeasureSession>(), store.read())
    }

    @Test
    fun `only the same photos and the same user can go on`() {
        val session = store.create(start)
        val state = MeasureState(dataset = Dataset("1.1.0", "id", emptyList()), sessions = listOf(session))
        assertEquals(true, state.canResume(session, "secret-user"))
        assertFalse(state.canResume(session, "another"))
        assertFalse(state.copy(dataset = Dataset("1.1.0", "other", emptyList())).canResume(session, "secret-user"))
        assertFalse(state.canResume(session + MeasureEvent.Closed("", null), "secret-user"))
    }

    @Test
    fun `only technical problems of a finished session can be redone`() {
        fun finished(vararg statuses: String, catalog: Long = 2) = statuses.foldIndexed(MeasureSession(start)) { index, session, status ->
            session + MeasureEvent.Finished(row.copy(sampleId = "T$index", status = status))
        } + MeasureEvent.Closed("", catalog)
        val state = MeasureState(dataset = Dataset("1.1.0", "id", emptyList()))
        assertFalse(state.canRedo(finished("recognized", "uncertain", "unknown", "not_sent"), "secret-user"))
        assertEquals(true, state.canRedo(finished("recognized", "error"), "secret-user"))
        assertEquals(true, state.canRedo(finished("timeout"), "secret-user"))
        assertFalse("another user", state.canRedo(finished("error"), "another"))
        assertFalse("another catalogue", state.canRedo(finished("error", catalog = 3), "secret-user"))
        assertFalse("still to be finished", state.canRedo(finished("error") + MeasureEvent.Reopened(""), "secret-user"))
    }
}
