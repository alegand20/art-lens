package it.artlens.mobile.history

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/** What the cloud knows about an entry. The names are saved in the database. */
enum class HistoryState {
    SENT,
    TO_SEND,

    /** Hidden from the user, until the cloud removes it too. */
    TO_REMOVE,

    /** The cloud said that the entry is wrong: it stays only on the phone and is not sent again. */
    REFUSED,
}

/**
 * @property entry JSON of [HistoryEntryDto].
 * @property mock true when the answer or the catalogue were invented by a mock.
 * @property simulatedPosition true when the user chose a fake position.
 * @property change grows every time the user changes the entry, to notice a change while the old one is being sent.
 */
@Entity(tableName = "history", primaryKeys = ["userId", "requestId"])
data class HistoryRow(
    val userId: String,
    val requestId: String,
    val recognizedAtMs: Long,
    val entry: String,
    val mock: Boolean,
    val simulatedPosition: Boolean,
    val state: HistoryState,
    val change: Long,
)

@Dao
interface HistoryDao {
    /** What the user sees, from the most recent. */
    @Query("SELECT * FROM history WHERE userId = :userId AND state != 'TO_REMOVE' ORDER BY recognizedAtMs DESC, requestId DESC")
    fun observe(userId: String): Flow<List<HistoryRow>>

    @Query("SELECT * FROM history WHERE userId = :userId")
    suspend fun all(userId: String): List<HistoryRow>

    @Query("SELECT * FROM history WHERE userId = :userId AND state IN ('TO_SEND', 'TO_REMOVE') ORDER BY recognizedAtMs")
    suspend fun pending(userId: String): List<HistoryRow>

    @Query("SELECT * FROM history WHERE userId = :userId AND requestId = :requestId")
    suspend fun find(userId: String, requestId: String): HistoryRow?

    @Upsert
    suspend fun write(rows: List<HistoryRow>)

    /** Nothing happens when the entry changed in the meantime. */
    @Query("UPDATE history SET state = :state WHERE userId = :userId AND requestId = :requestId AND `change` = :change")
    suspend fun setState(userId: String, requestId: String, change: Long, state: HistoryState)

    /** Nothing happens when the entry changed in the meantime. */
    @Query("DELETE FROM history WHERE userId = :userId AND requestId = :requestId AND `change` = :change")
    suspend fun delete(userId: String, requestId: String, change: Long)

    /** Adds or replaces an entry that must be sent. */
    @Transaction
    suspend fun save(row: HistoryRow) {
        val old = find(row.userId, row.requestId)
        write(listOf(row.copy(state = HistoryState.TO_SEND, change = (old?.change ?: 0) + 1)))
    }

    @Transaction
    suspend fun markToRemove(userId: String, requestId: String) {
        val old = find(userId, requestId) ?: return
        write(listOf(old.copy(state = HistoryState.TO_REMOVE, change = old.change + 1)))
    }

    /** As [markToRemove], for every entry that the user sees. */
    @Query("UPDATE history SET state = 'TO_REMOVE', `change` = `change` + 1 WHERE userId = :userId AND state != 'TO_REMOVE'")
    suspend fun markAllToRemove(userId: String)

    /**
     * The cloud wins, except on the entries that it does not know yet.
     *
     * @param complete true when [received] is the whole history: then the missing entries were removed from another phone.
     */
    @Transaction
    suspend fun merge(userId: String, received: List<HistoryRow>, complete: Boolean) {
        val saved = all(userId).associateBy { it.requestId }
        write(
            received.mapNotNull { row ->
                val old = saved[row.requestId] ?: return@mapNotNull row
                if (old.state != HistoryState.SENT) return@mapNotNull null
                row.copy(mock = old.mock, simulatedPosition = old.simulatedPosition, change = old.change)
            },
        )
        if (!complete) return
        val ids = received.mapTo(HashSet()) { it.requestId }
        saved.values.filter { it.state == HistoryState.SENT && it.requestId !in ids }
            .forEach { delete(userId, it.requestId, it.change) }
    }
}

/** Not in the database of the catalogue: that one is deleted when its tables change, this one has entries not sent yet. */
@Database(entities = [HistoryRow::class], version = 1)
abstract class HistoryDatabase : RoomDatabase() {
    abstract fun history(): HistoryDao
}
