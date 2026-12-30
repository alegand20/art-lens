package it.artlens.mobile.history

import androidx.annotation.StringRes
import it.artlens.mobile.R
import it.artlens.mobile.recognition.CaptureMode
import java.time.LocalDate
import java.time.ZoneId

/** @property empty what is said when no entry is accepted. */
enum class HistoryFilter(@param:StringRes val label: Int, @param:StringRes val empty: Int) {
    ALL(R.string.history_filter_all, R.string.history_empty),

    /** Not the photo of a book, a fake position or an artwork that was too far, see [HistoryNote.toRow]. */
    LIVE(R.string.history_filter_live, R.string.history_empty_live),

    /** Never confirmed by anybody. */
    MAYBE(R.string.history_filter_maybe, R.string.history_empty_maybe),
    ;

    fun accepts(entry: HistoryEntryDto): Boolean = when (this) {
        ALL -> true
        LIVE -> entry.seenLive
        MAYBE -> !entry.confirmed
    }
}

val HistoryEntryDto.seenLive: Boolean get() = mode == CaptureMode.ON_SITE.contractName

/** A status that this version does not know is not a confirmation. */
val HistoryEntryDto.confirmed: Boolean get() = status == "recognized"

/** By the user, in an itinerary. */
val HistoryEntryDto.markedByHand: Boolean get() = origin == FROM_ITINERARY

/** The entries of each day of the user. Days and entries keep the order of the list, from the most recent. */
fun List<HistoryItem>.byDay(zone: ZoneId): Map<LocalDate, List<HistoryItem>> =
    groupBy { it.recognizedAt.atZone(zone).toLocalDate() }
