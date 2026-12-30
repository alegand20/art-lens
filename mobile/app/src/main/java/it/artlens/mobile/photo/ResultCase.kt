package it.artlens.mobile.photo

import it.artlens.mobile.recognition.CaptureMode
import it.artlens.mobile.search.SearchAnswer
import it.artlens.mobile.search.SearchStep

/** What the screen says about a photo. */
enum class ResultCase {
    WAITING,
    RECOGNIZED,

    /** There is a proposal, never shown as certain. */
    MAYBE,
    UNCERTAIN,
    NOT_FOUND,

    /** The photo is not good and waits for the user. */
    NOT_SENT,

    /** Nobody gave an outcome. The phone may still have a proposal, see [PhotoResult.unconfirmed]. */
    FAILED,
    CANCELLED,
    UNREADABLE,
}

val PhotoResult.case: ResultCase
    get() = when (search) {
        null -> when {
            unreadable -> ResultCase.UNREADABLE
            report?.recognized != null -> ResultCase.RECOGNIZED
            // Only for a moment, before the photo is sent.
            else -> ResultCase.WAITING
        }
        SearchState.Paused -> ResultCase.NOT_SENT
        is SearchState.Running -> ResultCase.WAITING
        SearchState.Cancelled -> ResultCase.CANCELLED
        is SearchState.Failed -> ResultCase.FAILED
        is SearchState.Answered -> when (val outcome = search.answer.outcome) {
            is SearchAnswer.Recognized -> ResultCase.RECOGNIZED
            is SearchAnswer.Uncertain -> if (outcome.artwork != null) ResultCase.MAYBE else ResultCase.UNCERTAIN
            SearchAnswer.Unknown -> ResultCase.NOT_FOUND
        }
    }

enum class ResultAction { CANCEL, RETAKE, SEND_ANYWAY, RETRY, SHOW_ON_MAP, REFUSE }

/** The buttons, the most useful one first. */
val PhotoResult.actions: List<ResultAction>
    get() = when (case) {
        ResultCase.WAITING -> if (search is SearchState.Running) listOf(ResultAction.CANCEL) else emptyList()
        ResultCase.RECOGNIZED -> listOfNotNull(ResultAction.SHOW_ON_MAP.takeIf { card?.location != null }, ResultAction.REFUSE)
        ResultCase.MAYBE -> listOf(ResultAction.RETAKE, ResultAction.REFUSE)
        ResultCase.UNCERTAIN, ResultCase.NOT_FOUND, ResultCase.UNREADABLE -> listOf(ResultAction.RETAKE)
        ResultCase.NOT_SENT -> listOf(ResultAction.RETAKE, ResultAction.SEND_ANYWAY)
        ResultCase.CANCELLED -> listOf(ResultAction.RETRY)
        ResultCase.FAILED -> listOfNotNull(
            if ((search as SearchState.Failed).canRetry) ResultAction.RETRY else ResultAction.RETAKE,
            ResultAction.REFUSE.takeIf { shownArtwork != null },
        )
    }

/** The user can still say that "Live" had to be off. Not for a photo that nobody received. */
val PhotoResult.canBeDeclaredPicture: Boolean
    get() = request?.mode == CaptureMode.ON_SITE && case != ResultCase.WAITING && case != ResultCase.NOT_SENT

enum class Searcher { PHONE, EDGE, CLOUD }

/** @property running false when it has finished without finding the artwork. */
data class WaitingStep(val who: Searcher, val running: Boolean)

/**
 * Only what the app really knows. The edge usually asks the cloud by itself, and the app finds it out with the answer.
 *
 * @receiver null while the phone is still looking at the photo.
 */
fun PhotoResult?.waitingSteps(): List<WaitingStep> {
    if (this == null) return listOf(WaitingStep(Searcher.PHONE, running = true))
    val asked = when ((search as? SearchState.Running)?.step) {
        null -> listOf(Searcher.PHONE)
        SearchStep.EDGE -> listOf(Searcher.PHONE, Searcher.EDGE)
        SearchStep.CLOUD, SearchStep.WAITING_FOR_CLOUD -> Searcher.entries
    }
    return asked.map { WaitingStep(it, running = search is SearchState.Running && it == asked.last()) }
}
