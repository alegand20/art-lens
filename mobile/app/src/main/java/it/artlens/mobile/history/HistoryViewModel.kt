package it.artlens.mobile.history

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import it.artlens.mobile.auth.accounts
import it.artlens.mobile.network.ApiException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.seconds

/**
 * @property items null until the database is read.
 * @property refreshes how many times the history was updated. [refreshing] may be too short to be seen by the screen.
 * @property upToDate false when the cloud did not answer: then [items] are only the ones of this phone.
 */
data class HistoryUiState(
    val items: List<HistoryItem>? = null,
    val refreshing: Boolean = false,
    val upToDate: Boolean = true,
    val refreshes: Int = 0,
)

class HistoryViewModel(application: Application) : AndroidViewModel(application) {
    private val history = appHistory(application)
    private val exchange = MutableStateFlow(HistoryUiState())
    private var refreshing: Job? = null
    private var refreshedUser: String? = null

    /** It follows the user: after a sign-out nobody sees the entries of the previous one. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<HistoryUiState> = accounts.user
        .flatMapLatest { user -> if (user == null) flowOf(null) else history.observe(user.id) }
        .combine(exchange) { items, exchange -> exchange.copy(items = items) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5.seconds.inWholeMilliseconds), HistoryUiState())

    /** For who only reads the history of this phone, such as the map: a new phone has nothing until the cloud answers once. */
    fun refreshFirstTime() {
        if (accounts.user.value?.id != refreshedUser) refresh()
    }

    fun refresh() {
        val user = accounts.user.value ?: return
        refreshing?.cancel()
        refreshing = viewModelScope.launch {
            exchange.update { it.copy(refreshing = true, refreshes = it.refreshes + 1) }
            val done = try {
                history.refresh(user.id)
                refreshedUser = user.id
                true
            } catch (e: ApiException) {
                Log.w(TAG, "history not updated: ${e.message}")
                false
            }
            exchange.update { it.copy(refreshing = false, upToDate = done) }
        }
    }

    /** The entry disappears at once. If the cloud does not answer, it is told the next time. */
    fun remove(requestId: String) = change { userId -> history.remove(userId, requestId) }

    /** As [remove], for the whole list. */
    fun removeAll() = change { userId -> history.removeAll(userId) }

    private fun change(write: suspend (userId: String) -> Unit) {
        val user = accounts.user.value ?: return
        viewModelScope.launch {
            write(user.id)
            try {
                history.send(user.id)
            } catch (e: ApiException) {
                Log.w(TAG, "history not sent: ${e.message}")
            }
        }
    }

    private companion object {
        const val TAG = "History"
    }
}
