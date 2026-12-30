package it.artlens.mobile.itinerary

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import it.artlens.mobile.auth.accounts
import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.history.appHistory
import it.artlens.mobile.network.ApiException
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * @property loaded false until the database is read: only then it is known that there is no active itinerary.
 * @property active null when there is none.
 */
data class VisitState(val loaded: Boolean = false, val active: Visit? = null)

/** What the user does with the active itinerary. */
class VisitViewModel(application: Application) : AndroidViewModel(application) {
    private val visits = appVisits(application)
    private val history = appHistory(application)

    /** It follows the user: another one has their own itinerary. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<VisitState> = accounts.user
        .flatMapLatest { user -> if (user == null) flowOf(VisitState()) else visits.observe(user.id).map { VisitState(loaded = true, it) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5.seconds.inWholeMilliseconds), VisitState())

    fun start(chosen: OpenedItinerary, from: PointDto?) {
        val itinerary = chosen.answer ?: return
        change { userId -> visits.start(userId, itinerary, chosen.chosenStops.map { it.stopId }, from) }
    }

    fun reorder(moment: VisitMoment) = change { userId -> visits.reorder(userId, moment) }

    fun setReturns(returns: Boolean, moment: VisitMoment) = change { userId -> visits.setReturns(userId, returns, moment) }

    fun remove(stopId: String, moment: VisitMoment) = change { userId -> visits.remove(userId, stopId, moment) }

    fun restore(stopId: String, moment: VisitMoment) = change { userId -> visits.restore(userId, stopId, moment) }

    fun setSeen(artworkId: String, seen: Boolean, moment: VisitMoment) = change { userId ->
        if (seen) visits.mark(userId, artworkId, moment) else visits.unmark(userId, artworkId)
    }

    /** What the cloud does not receive now stays on the phone until the next time, as for the photos. */
    fun conclude(photoIds: Set<String>) = change { userId ->
        withContext(NonCancellable) { visits.conclude(userId, photoIds) }
        try {
            history.send(userId)
        } catch (e: ApiException) {
            Log.w(TAG, "history not sent: ${e.message}")
        }
    }

    fun abandon() = change { userId -> visits.abandon(userId) }

    private fun change(write: suspend (userId: String) -> Unit) {
        val user = accounts.user.value ?: return
        viewModelScope.launch { write(user.id) }
    }

    private companion object {
        const val TAG = "Visit"
    }
}
