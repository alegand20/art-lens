package it.artlens.mobile.itinerary

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Relation
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Update
import it.artlens.mobile.history.appHistory
import kotlinx.coroutines.flow.Flow

/**
 * The active itinerary of a user: the key allows only one. The position of the user is never here.
 *
 * @property itinerary JSON of [ItineraryDto], with the removed stops too.
 * @property chosenIds JSON list of the stops to visit, in order.
 */
@Entity(tableName = "visit")
data class VisitRow(
    @PrimaryKey val userId: String,
    val itinerary: String,
    val chosenIds: String,
    val returns: Boolean,
    val lengthM: Double?,
    val startedAtMs: Long,
    val mock: Boolean,
)

/**
 * An artwork of the active itinerary that the user marked by hand. The ones recognized with a photo are not here: they are
 * already in the history.
 *
 * @property requestId of its future entry in the history.
 * @property onSite true when the user was close to the artwork. Only this answer is saved, not the position.
 */
@Entity(tableName = "mark", primaryKeys = ["userId", "artworkId"])
data class MarkRow(
    val userId: String,
    val artworkId: String,
    val requestId: String,
    val markedAtMs: Long,
    val onSite: Boolean,
    val simulatedPosition: Boolean,
)

data class VisitWithMarks(
    @Embedded val visit: VisitRow,
    @Relation(parentColumn = "userId", entityColumn = "userId") val marks: List<MarkRow>,
)

@Dao
interface VisitDao {
    @Transaction
    @Query("SELECT * FROM visit WHERE userId = :userId")
    fun observe(userId: String): Flow<VisitWithMarks?>

    @Transaction
    @Query("SELECT * FROM visit WHERE userId = :userId")
    suspend fun find(userId: String): VisitWithMarks?

    /** Nothing happens when the user already has one. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun start(row: VisitRow)

    @Update
    suspend fun write(row: VisitRow)

    /** An artwork already marked keeps its first time. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun mark(row: MarkRow)

    @Query("DELETE FROM mark WHERE userId = :userId AND artworkId = :artworkId")
    suspend fun unmark(userId: String, artworkId: String)

    @Query("DELETE FROM visit WHERE userId = :userId")
    suspend fun deleteVisit(userId: String)

    @Query("DELETE FROM mark WHERE userId = :userId")
    suspend fun deleteMarks(userId: String)

    /** The itinerary is over: the next one must not find the marks of this one. */
    @Transaction
    suspend fun close(userId: String) {
        deleteMarks(userId)
        deleteVisit(userId)
    }
}

/** Not in the database of the history: a new table there would need a migration of entries that may not be sent yet. */
@Database(
    entities = [VisitRow::class, MarkRow::class],
    version = 2,
    // Version 2 only adds the table of the marks: an itinerary already started stays.
    autoMigrations = [AutoMigration(from = 1, to = 2)],
)
abstract class VisitDatabase : RoomDatabase() {
    abstract fun visits(): VisitDao
}

private var instance: VisitRepository? = null

/** One for the whole app, because the database must be opened only once. */
@Synchronized
fun appVisits(context: Context): VisitRepository = instance ?: run {
    // Without "fallbackToDestructiveMigration": an itinerary must not disappear with an update of the app.
    val database = Room.databaseBuilder(context.applicationContext, VisitDatabase::class.java, "visits.db").build()
    VisitRepository(database.visits(), appHistory(context)).also { instance = it }
}
