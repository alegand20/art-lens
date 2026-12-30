package it.artlens.mobile.itinerary

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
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

@Dao
interface VisitDao {
    @Query("SELECT * FROM visit WHERE userId = :userId")
    fun observe(userId: String): Flow<VisitRow?>

    @Query("SELECT * FROM visit WHERE userId = :userId")
    suspend fun find(userId: String): VisitRow?

    /** Nothing happens when the user already has one. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun start(row: VisitRow)

    @Update
    suspend fun write(row: VisitRow)
}

/** Not in the database of the history: a new table there would need a migration of entries that may not be sent yet. */
@Database(entities = [VisitRow::class], version = 1)
abstract class VisitDatabase : RoomDatabase() {
    abstract fun visits(): VisitDao
}

private var instance: VisitRepository? = null

/** One for the whole app, because the database must be opened only once. */
@Synchronized
fun appVisits(context: Context): VisitRepository = instance ?: run {
    // Without "fallbackToDestructiveMigration": an itinerary must not disappear with an update of the app.
    val database = Room.databaseBuilder(context.applicationContext, VisitDatabase::class.java, "visits.db").build()
    VisitRepository(database.visits()).also { instance = it }
}
