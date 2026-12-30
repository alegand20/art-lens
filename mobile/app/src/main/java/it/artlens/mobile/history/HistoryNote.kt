package it.artlens.mobile.history

import it.artlens.mobile.catalog.ArtworkCardDto
import it.artlens.mobile.location.SearchArea
import it.artlens.mobile.location.distanceM
import it.artlens.mobile.recognition.CaptureMode
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * A result with a card, to be saved in the history.
 *
 * @property confirmed false for "Forse è…".
 * @property resolvedBy `mobile`, `edge` or `cloud`.
 * @property area where the user was, null for a photo of a picture. It is only used here and never saved.
 * @property mock true when a mock invented the answer or the catalogue.
 */
data class HistoryNote(
    val requestId: String,
    val card: ArtworkCardDto,
    val confirmed: Boolean,
    val resolvedBy: String,
    val area: SearchArea?,
    val mock: Boolean,
) {
    fun toRow(userId: String, now: Instant): HistoryRow {
        val time = now.truncatedTo(ChronoUnit.SECONDS)
        val entry = HistoryEntryDto(
            recognizedAt = time.toString(),
            mode = (if (isVisit()) CaptureMode.ON_SITE else CaptureMode.IMAGE_ONLY).contractName,
            status = if (confirmed) "recognized" else "uncertain",
            resolvedBy = resolvedBy,
            artwork = card,
        )
        return entry.toRow(userId, requestId, mock, area?.simulated ?: false, HistoryState.TO_SEND)
    }

    /** With a fake position, or far from the artwork, the user was not in front of it. */
    private fun isVisit(): Boolean {
        if (area == null || area.simulated) return false
        return card.location == null || distanceM(area.center, card.location) <= MAX_VISIT_M
    }

    private companion object {
        /** PROVISIONAL. Big monuments are photographed from far away, but not from another city. */
        const val MAX_VISIT_M = 5_000.0
    }
}
