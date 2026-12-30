package it.artlens.mobile.history

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/** Real database in memory, SYNTHETIC rows. */
@RunWith(AndroidJUnit4::class)
class HistoryDatabaseTest {
    private val database = Room.inMemoryDatabaseBuilder(
        InstrumentationRegistry.getInstrumentation().targetContext,
        HistoryDatabase::class.java,
    ).build()
    private val dao = database.history()

    @After
    fun close() = database.close()

    @Test
    fun theUserSeesOnlyTheirEntriesFromTheMostRecent() = runBlocking {
        dao.save(row("old", time = 1))
        dao.save(row("new", time = 3))
        dao.save(row("removed", time = 2))
        dao.save(row("other user", time = 4, user = "bob"))
        dao.markToRemove("alice", "removed")
        assertEquals(listOf("new", "old"), dao.observe("alice").first().map { it.requestId })
        assertEquals(listOf("old", "removed", "new"), dao.pending("alice").map { it.requestId })
    }

    @Test
    fun theSameRequestReplacesTheEntry() = runBlocking {
        dao.save(row("a", time = 1))
        dao.save(row("a", time = 2))
        val saved = dao.all("alice").single()
        assertEquals(2L, saved.recognizedAtMs)
        assertEquals(2L, saved.change)
    }

    @Test
    fun anOldChangeDoesNotTouchTheNewOne() = runBlocking {
        dao.save(row("a"))
        dao.save(row("a"))
        dao.setState("alice", "a", change = 1, HistoryState.SENT)
        dao.delete("alice", "a", change = 1)
        assertEquals(HistoryState.TO_SEND, dao.find("alice", "a")!!.state)
        dao.setState("alice", "a", change = 2, HistoryState.SENT)
        assertEquals(HistoryState.SENT, dao.find("alice", "a")!!.state)
        dao.delete("alice", "a", change = 2)
        assertNull(dao.find("alice", "a"))
    }

    @Test
    fun removingEverythingHidesOnlyTheEntriesOfTheUser() = runBlocking {
        listOf("sent", "pending").forEach { dao.save(row(it)) }
        dao.setState("alice", "sent", change = 1, HistoryState.SENT)
        dao.save(row("other", user = "bob"))
        dao.markAllToRemove("alice")
        assertEquals(emptyList<HistoryRow>(), dao.observe("alice").first())
        assertEquals(listOf(HistoryState.TO_REMOVE to 2L, HistoryState.TO_REMOVE to 2L), dao.pending("alice").map { it.state to it.change })
        dao.markAllToRemove("alice")
        assertEquals("the ones already hidden do not change", listOf(2L, 2L), dao.pending("alice").map { it.change })
        assertEquals(listOf("other"), dao.observe("bob").first().map { it.requestId })
    }

    @Test
    fun theCloudWinsExceptOnWhatItDoesNotKnow() = runBlocking {
        listOf("sent", "elsewhere", "pending").forEach { dao.save(row(it)) }
        listOf("sent", "elsewhere").forEach { dao.setState("alice", it, change = 1, HistoryState.SENT) }
        val received = listOf(row("sent", time = 9), row("pending", time = 9), row("other phone", time = 9))
            .map { it.copy(state = HistoryState.SENT) }
        dao.merge("alice", received, complete = false)
        assertEquals(setOf("sent", "elsewhere", "pending", "other phone"), dao.all("alice").map { it.requestId }.toSet())
        dao.merge("alice", received, complete = true)
        val saved = dao.all("alice").associateBy { it.requestId }
        assertEquals(setOf("sent", "pending", "other phone"), saved.keys)
        assertEquals(9L, saved.getValue("sent").recognizedAtMs)
        assertEquals(1L to HistoryState.TO_SEND, saved.getValue("pending").let { it.recognizedAtMs to it.state })
    }

    private fun row(id: String, time: Long = 1, user: String = "alice") =
        HistoryRow(user, id, time, entry = "{}", mock = false, simulatedPosition = false, HistoryState.TO_SEND, change = 0)
}
