package it.artlens.mobile.itinerary

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import it.artlens.mobile.auth.accounts
import it.artlens.mobile.catalog.PointDto
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.seconds

/**
 * @property loaded false until the database is read: only then it is known that there is no active itinerary.
 * @property active null when there is none.
 */
data class VisitState(val loaded: Boolean = false, val active: Visit? = null)

/** What the user does with the active itinerary. The position is always the one of that moment, null when it is not known. */
class VisitViewModel(application: Application) : AndroidViewModel(application) {
    private val visits = appVisits(application)

    /** It follows the user: another one has their own itinerary. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<VisitState> = accounts.user
        .flatMapLatest { user -> if (user == null) flowOf(VisitState()) else visits.observe(user.id).map { VisitState(loaded = true, it) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5.seconds.inWholeMilliseconds), VisitState())

    fun start(chosen: OpenedItinerary, from: PointDto?) {
        val itinerary = chosen.answer ?: return
        change { userId -> visits.start(userId, itinerary, chosen.chosenStops.map { it.stopId }, from) }
    }

    fun reorder(from: PointDto) = change { userId -> visits.reorder(userId, from) }

    fun setReturns(returns: Boolean, from: PointDto?) = change { userId -> visits.setReturns(userId, returns, from) }

    fun remove(stopId: String, from: PointDto?) = change { userId -> visits.remove(userId, stopId, from) }

    fun restore(stopId: String, from: PointDto?) = change { userId -> visits.restore(userId, stopId, from) }

    private fun change(write: suspend (userId: String) -> Unit) {
        val user = accounts.user.value ?: return
        viewModelScope.launch { write(user.id) }
    }
}
