package it.artlens.mobile.history

import it.artlens.mobile.network.ApiException
import it.artlens.mobile.network.contractJson
import it.artlens.mobile.nodes.CloudApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.DateTimeException
import java.time.Instant
import java.time.OffsetDateTime

/** One line of the history. */
data class HistoryItem(
    val requestId: String,
    val recognizedAt: Instant,
    val entry: HistoryEntryDto,
    val mock: Boolean,
    val simulatedPosition: Boolean,
    val state: HistoryState,
)

/**
 * History of every user of this phone. The phone writes first in its database and then tells the cloud, so that nothing
 * is lost without network. The same history is then found on every phone.
 *
 * @param cloud client that sends only the token of this user, see [userToken].
 */
class HistoryRepository(private val dao: HistoryDao, private val cloud: (userId: String) -> CloudApi) {
    /** Changes are written in the order in which the user made them. */
    private val writing = Mutex()

    /** One exchange with the cloud at a time. */
    private val exchanging = Mutex()

    /** From the most recent entry. */
    fun observe(userId: String): Flow<List<HistoryItem>> = dao.observe(userId).map { rows -> rows.map { it.toItem() } }

    /** A note with the same `request_id` replaces the old one. */
    suspend fun save(userId: String, note: HistoryNote, now: Instant = Instant.now()) =
        writing.withLock { dao.save(note.toRow(userId, now)) }

    /** At the end of an itinerary. */
    suspend fun saveMarked(userId: String, artworks: List<MarkedArtwork>) =
        writing.withLock { artworks.forEach { dao.save(it.toRow(userId)) } }

    /** The user does not see it any more, the cloud removes it as soon as possible. */
    suspend fun remove(userId: String, requestId: String) = writing.withLock { dao.markToRemove(userId, requestId) }

    /** As [remove], for all the entries of this phone. The contract removes them from the cloud one at a time. */
    suspend fun removeAll(userId: String) = writing.withLock { dao.markAllToRemove(userId) }

    /** Tells the cloud what it does not know yet. @throws ApiException when something is still to be sent. */
    suspend fun send(userId: String) = exchanging.withLock { sendPending(userId, cloud(userId)) }

    /** Sends the changes, then takes the history of the user from the cloud. @throws ApiException nothing is lost. */
    suspend fun refresh(userId: String) = exchanging.withLock {
        val cloud = cloud(userId)
        sendPending(userId, cloud)
        val rows = mutableListOf<HistoryRow>()
        var cursor: String? = null
        var pages = 0
        do {
            val page = cloud.history(cursor)
            page.items.mapTo(rows) {
                it.toEntry().toRow(userId, it.requestId, cloud.isMock, simulatedPosition = false, HistoryState.SENT)
            }
            cursor = page.nextCursor
        } while (cursor != null && ++pages < MAX_PAGES)
        dao.merge(userId, rows, complete = cursor == null)
    }

    /** An entry changed while it is being sent stays pending: whoever changed it calls [send] again. */
    private suspend fun sendPending(userId: String, cloud: CloudApi) {
        var problem: ApiException? = null
        for (row in dao.pending(userId)) {
            // Invented data never reach the real cloud.
            if (row.mock && !cloud.isMock) {
                if (row.state == HistoryState.TO_REMOVE) dao.delete(userId, row.requestId, row.change)
                continue
            }
            try {
                if (row.state == HistoryState.TO_REMOVE) {
                    cloud.removeHistoryEntry(row.requestId)
                    dao.delete(userId, row.requestId, row.change)
                } else {
                    cloud.saveHistoryEntry(row.requestId, contractJson.decodeFromString<HistoryEntryDto>(row.entry))
                    dao.setState(userId, row.requestId, row.change, HistoryState.SENT)
                }
            } catch (_: ApiException.Refused) {
                // It would be refused again.
                if (row.state == HistoryState.TO_REMOVE) {
                    dao.delete(userId, row.requestId, row.change)
                } else {
                    dao.setState(userId, row.requestId, row.change, HistoryState.REFUSED)
                }
            } catch (e: ApiException) {
                // A wrong answer may be only about this entry, the other problems are about all of them.
                if (e !is ApiException.InvalidAnswer) throw e
                problem = problem ?: e
            }
        }
        problem?.let { throw it }
    }

    private companion object {
        /** PROVISIONAL, 50 entries each. */
        const val MAX_PAGES = 20
    }
}

/** @throws ApiException.InvalidAnswer when the time cannot be read. */
internal fun HistoryEntryDto.toRow(
    userId: String,
    requestId: String,
    mock: Boolean,
    simulatedPosition: Boolean,
    state: HistoryState,
): HistoryRow {
    val time = try {
        OffsetDateTime.parse(recognizedAt).toInstant()
    } catch (e: DateTimeException) {
        throw ApiException.InvalidAnswer("Wrong time in the history", e)
    }
    return HistoryRow(userId, requestId, time.toEpochMilli(), contractJson.encodeToString(this), mock, simulatedPosition, state, change = 0)
}

private fun HistoryRow.toItem() = HistoryItem(
    requestId,
    Instant.ofEpochMilli(recognizedAtMs),
    contractJson.decodeFromString<HistoryEntryDto>(entry),
    mock,
    simulatedPosition,
    state,
)

/**
 * Token of one user only. If another one signs in while the history is being sent, nothing more is sent: otherwise the
 * entries of the first would end up in the history of the second.
 */
fun userToken(
    userId: String,
    currentUserId: () -> String?,
    token: suspend (refresh: Boolean) -> String?,
): suspend (Boolean) -> String? = { refresh ->
    val value = if (currentUserId() == userId) token(refresh) else null
    if (value == null || currentUserId() != userId) throw ApiException.NoToken()
    value
}
