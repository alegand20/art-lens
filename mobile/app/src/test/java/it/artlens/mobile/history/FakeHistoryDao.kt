package it.artlens.mobile.history

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/** The queries of [HistoryDao] on a list. The real ones are tested on the emulator by HistoryDatabaseTest. */
class FakeHistoryDao : HistoryDao {
    val rows = MutableStateFlow(emptyList<HistoryRow>())

    override fun observe(userId: String): Flow<List<HistoryRow>> = rows.map { all ->
        all.filter { it.userId == userId && it.state != HistoryState.TO_REMOVE }.sortedByDescending { it.recognizedAtMs }
    }

    override suspend fun all(userId: String) = rows.value.filter { it.userId == userId }

    override suspend fun pending(userId: String) =
        all(userId).filter { it.state == HistoryState.TO_SEND || it.state == HistoryState.TO_REMOVE }.sortedBy { it.recognizedAtMs }

    override suspend fun find(userId: String, requestId: String) = all(userId).find { it.requestId == requestId }

    override suspend fun write(rows: List<HistoryRow>) = rows.forEach { new ->
        this.rows.value = this.rows.value.filterNot { it.userId == new.userId && it.requestId == new.requestId } + new
    }

    override suspend fun markAllToRemove(userId: String) =
        write(all(userId).filter { it.state != HistoryState.TO_REMOVE }.map { it.copy(state = HistoryState.TO_REMOVE, change = it.change + 1) })

    override suspend fun setState(userId: String, requestId: String, change: Long, state: HistoryState) {
        find(userId, requestId)?.takeIf { it.change == change }?.let { write(listOf(it.copy(state = state))) }
    }

    override suspend fun delete(userId: String, requestId: String, change: Long) {
        rows.value = rows.value.filterNot { it.userId == userId && it.requestId == requestId && it.change == change }
    }
}
