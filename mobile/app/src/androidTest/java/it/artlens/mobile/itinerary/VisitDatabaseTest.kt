package it.artlens.mobile.itinerary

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
class VisitDatabaseTest {
    private val database = Room.inMemoryDatabaseBuilder(
        InstrumentationRegistry.getInstrumentation().targetContext,
        VisitDatabase::class.java,
    ).build()
    private val dao = database.visits()

    @After
    fun close() = database.close()

    @Test
    fun aSecondItineraryDoesNotReplaceTheActiveOne() = runBlocking {
        dao.start(row("alice", "first"))
        dao.start(row("alice", "second"))
        dao.start(row("bob", "third"))
        assertEquals("first", dao.observe("alice").first()!!.itinerary)
        assertEquals("third", dao.find("bob")!!.itinerary)
    }

    @Test
    fun aChangeTouchesOnlyTheItineraryOfTheUser() = runBlocking {
        dao.start(row("alice", "a"))
        dao.start(row("bob", "b"))
        val changed = row("alice", "a").copy(returns = false, lengthM = null)
        dao.write(changed)
        dao.write(row("carol", "never started"))
        assertEquals(changed, dao.find("alice"))
        assertEquals(row("bob", "b"), dao.find("bob"))
        assertNull(dao.find("carol"))
    }

    private fun row(user: String, itinerary: String) = VisitRow(user, itinerary, "[]", returns = true, lengthM = 7_600.0, startedAtMs = 1, mock = true)
}
