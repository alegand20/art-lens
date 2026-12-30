package it.artlens.mobile.photo

import android.graphics.Bitmap
import it.artlens.mobile.catalog.ArtworkCardDto
import it.artlens.mobile.history.HistoryNote
import it.artlens.mobile.recognition.CaptureMode
import it.artlens.mobile.recognition.PhotoQuality
import it.artlens.mobile.search.ArtworkName
import it.artlens.mobile.search.SearchAnswer
import it.artlens.mobile.search.SearchFailure
import it.artlens.mobile.search.SearchRequest
import it.artlens.mobile.search.SearchStep
import kotlin.time.Duration

/** Why a photo goes to the edge without any comparison on the phone. */
enum class DirectToEdge { PICTURE, GALLERY, NO_POSITION, NOTHING_NEARBY, OTHER_MODEL }

/** What happens to a photo sent to the edges and to the cloud. */
sealed interface SearchState {
    /** The photo is not good and nobody received it: the user decides. */
    data object Paused : SearchState

    data class Running(val step: SearchStep) : SearchState
    data object Cancelled : SearchState
    data class Answered(val answer: SearchAnswer, val time: Duration) : SearchState

    /**
     * It does not mean that the artwork is unknown.
     *
     * @property failure null when the photo could not be read.
     */
    data class Failed(val canRetry: Boolean, val failure: SearchFailure?) : SearchState
}

/**
 * Exactly one of [report] and [direct] is not null, or [unreadable] is true.
 *
 * @property request question for the edges and the cloud, ready also when the phone recognized the photo. Null only when the photo is not readable.
 * @property quality null when it could not be measured.
 * @property search null when the phone was enough.
 */
data class PhotoResult(
    val number: Int,
    val thumbnail: Bitmap?,
    val simulatedPosition: Boolean = false,
    val report: PhotoReport? = null,
    val direct: DirectToEdge? = null,
    val unreadable: Boolean = false,
    val request: SearchRequest? = null,
    val search: SearchState? = null,
    val quality: PhotoQuality? = null,
) {
    /** When somebody recognized the artwork, a bad photo does not matter. */
    val qualityProblem: PhotoQuality.Problem?
        get() {
            val recognized = when (search) {
                null -> report?.recognized != null
                is SearchState.Answered -> search.answer.outcome is SearchAnswer.Recognized
                else -> false
            }
            return quality?.problem.takeIf { !recognized }
        }

    /**
     * Last resort: neither the edges nor the cloud searched, and the phone has a proposal that it cannot confirm.
     */
    val unconfirmed: ArtworkName?
        get() = report?.proposal?.takeIf {
            search is SearchState.Failed && search.failure?.nobodySearched == true && request?.mode == CaptureMode.ON_SITE && it !in request.excluded
        }

    /** The artwork that the user sees as the answer or as the proposal. */
    val shownArtwork: ArtworkName?
        get() = when (search) {
            null -> report?.recognized
            is SearchState.Answered -> search.answer.outcome.artwork?.let { ArtworkName(it.artworkId, it.name) }
            else -> unconfirmed
        }

    /** Card of [shownArtwork]. */
    val card: ArtworkCardDto?
        get() = when {
            search is SearchState.Answered -> search.answer.outcome.artwork
            shownArtwork != null -> report?.bestCard
            else -> null
        }

    /** True when the shown answer was invented by a mock. */
    val mock: Boolean
        get() = if (search is SearchState.Answered) search.answer.mock else shownArtwork != null && report?.mock == true

    /** Null when nothing must be in the history. */
    fun toHistoryNote(): HistoryNote? {
        val card = card ?: return null
        if (request == null) return null
        val resolvedBy = (search as? SearchState.Answered)?.answer?.resolvedBy ?: "mobile"
        return HistoryNote(request.requestId, card, confirmed = case == ResultCase.RECOGNIZED, resolvedBy, request.area, mock)
    }
}
