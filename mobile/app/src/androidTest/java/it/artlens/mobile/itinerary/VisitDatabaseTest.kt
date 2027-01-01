package it.artlens.mobile.itinerary

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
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

    @get:Rule
    val migration = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), VisitDatabase::class.java)

    @After
    fun close() = database.close()

    @Test
    fun aSecondItineraryDoesNotReplaceTheActiveOne() = runBlocking {
        dao.start(row("alice", "first"))
        dao.start(row("alice", "second"))
        dao.start(row("bob", "third"))
        assertEquals("first", dao.observe("alice").first()!!.visit.itinerary)
        assertEquals("third", dao.find("bob")!!.visit.itinerary)
    }

    @Test
    fun aChangeTouchesOnlyTheItineraryOfTheUser() = runBlocking {
        dao.start(row("alice", "a"))
        dao.start(row("bob", "b"))
        val changed = row("alice", "a").copy(returns = false, lengthM = null)
        dao.write(changed)
        dao.write(row("carol", "never started"))
        assertEquals(changed, dao.find("alice")!!.visit)
        assertEquals(row("bob", "b"), dao.find("bob")!!.visit)
        assertNull(dao.find("carol"))
    }

    @Test
    fun theMarksEndWithTheirItinerary() = runBlocking {
        for (user in listOf("alice", "bob")) {
            dao.start(row(user, "first"))
            dao.mark(mark(user, "a", "1"))
            dao.mark(mark(user, "a", "2"))
            dao.mark(mark(user, "b", "3"))
        }
        assertEquals("an artwork is marked once", setOf("1", "3"), dao.observe("alice").first()!!.marks.map { it.requestId }.toSet())
        dao.unmark("alice", "b")
        assertEquals(listOf(mark("alice", "a", "1")), dao.find("alice")!!.marks)
        dao.close("alice")
        assertNull(dao.find("alice"))
        assertEquals(2, dao.find("bob")!!.marks.size)
        dao.start(row("alice", "second"))
        assertEquals(emptyList<MarkRow>(), dao.find("alice")!!.marks)
    }

    /** A phone can have an itinerary started with version 1, which had no marks. */
    @Test
    fun anItineraryOfTheFirstVersionStays() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        migration.createDatabase(OLD, 1).use {
            it.execSQL("INSERT INTO visit VALUES ('alice', 'started before', '[]', 1, 7600.0, 1, 1)")
        }
        migration.runMigrationsAndValidate(OLD, 2, true).close()
        val updated = Room.databaseBuilder(context, VisitDatabase::class.java, OLD).build()
        try {
            assertEquals(VisitWithMarks(row("alice", "started before"), emptyList()), updated.visits().find("alice"))
            updated.visits().mark(mark("alice", "a", "1"))
            assertEquals(1, updated.visits().find("alice")!!.marks.size)
        } finally {
            updated.close()
            context.deleteDatabase(OLD)
        }
    }

    private fun mark(user: String, artwork: String, request: String) =
        MarkRow(user, artwork, request, markedAtMs = 1, onSite = true, simulatedPosition = false)

    private fun row(user: String, itinerary: String) = VisitRow(user, itinerary, "[]", returns = true, lengthM = 7_600.0, startedAtMs = 1, mock = true)

    private companion object {
        const val OLD = "visits-test.db"
    }
}
