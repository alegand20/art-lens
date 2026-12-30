package it.artlens.mobile.location

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

enum class LocationPermission { NONE, APPROXIMATE, PRECISE }

interface LocationSource {
    fun permission(): LocationPermission

    /** False when the user turned off the position of the whole phone. */
    fun isEnabled(): Boolean

    /** Follows the phone until it is cancelled. The permission must already be granted. */
    fun positions(): Flow<PhonePosition>
}

sealed interface PositionStatus {
    data object NoPermission : PositionStatus
    data object Off : PositionStatus
    data object Searching : PositionStatus

    /** The user allowed only the approximate position, which is never good enough. */
    data object Approximate : PositionStatus
    data class Imprecise(val errorM: Double) : PositionStatus
    data class Ready(val area: SearchArea, val errorM: Double) : PositionStatus
}

/** Keeps the last position in memory only. It is never saved nor logged. */
class PositionTracker(
    private val source: LocationSource,
    private val maxWait: Duration = 3.seconds,
    private val now: () -> Duration,
) {
    private val latest = MutableStateFlow<PhonePosition?>(null)

    /** Follows the phone until it is cancelled. */
    suspend fun run() {
        if (source.permission() != LocationPermission.NONE) source.positions().collect { latest.value = it }
    }

    fun status(): PositionStatus {
        val permission = source.permission()
        if (permission == LocationPermission.NONE) return PositionStatus.NoPermission
        val position = latest.value
        // A position just found is still good if the user turns the GPS off.
        position?.searchArea(now())?.let { return PositionStatus.Ready(it, position.errorM(now())) }
        return when {
            !source.isEnabled() -> PositionStatus.Off
            permission == LocationPermission.APPROXIMATE -> PositionStatus.Approximate
            position == null -> PositionStatus.Searching
            else -> PositionStatus.Imprecise(position.errorM(now()))
        }
    }

    /** Waits a little when the position is still being searched. Null when there is no usable position. */
    suspend fun areaForShot(): SearchArea? = when (val status = status()) {
        is PositionStatus.Ready -> status.area
        PositionStatus.Searching, is PositionStatus.Imprecise ->
            withTimeoutOrNull(maxWait) { latest.mapNotNull { it?.searchArea(now()) }.first() }
        PositionStatus.NoPermission, PositionStatus.Off, PositionStatus.Approximate -> null
    }
}
