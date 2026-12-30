package it.artlens.mobile.history

import it.artlens.mobile.catalog.ArtworkCardDto
import it.artlens.mobile.recognition.CaptureMode
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * An artwork that the user marked by hand in an itinerary, to be saved in the history. Nobody recognized it.
 *
 * @property requestId created when the user marked it, so that saving it twice leaves one entry.
 * @property onSite true when the user was close to the artwork in that moment.
 * @property mock true when the itinerary was invented by a mock.
 */
data class MarkedArtwork(
    val requestId: String,
    val itineraryId: String,
    val card: ArtworkCardDto,
    val markedAt: Instant,
    val onSite: Boolean,
    val simulatedPosition: Boolean,
    val mock: Boolean,
) {
    /** The contract wants `recognized` and `mobile` also here: it is `origin` that says that this is not a recognition. */
    fun toRow(userId: String): HistoryRow {
        val entry = HistoryEntryDto(
            recognizedAt = markedAt.truncatedTo(ChronoUnit.SECONDS).toString(),
            mode = (if (onSite) CaptureMode.ON_SITE else CaptureMode.IMAGE_ONLY).contractName,
            status = "recognized",
            resolvedBy = "mobile",
            artwork = card,
            origin = FROM_ITINERARY,
            itineraryId = itineraryId,
        )
        return entry.toRow(userId, requestId, mock, simulatedPosition, HistoryState.TO_SEND)
    }
}
