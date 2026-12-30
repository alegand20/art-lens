package it.artlens.mobile.photo

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import it.artlens.mobile.R
import it.artlens.mobile.network.ApiException
import it.artlens.mobile.search.SearchFailure
import it.artlens.mobile.search.SearchStep

/** Why nobody gave an outcome, in simple words. @param failure null when the photo could not be read. */
@Composable
fun failureText(failure: SearchFailure?): String {
    if (failure == null) return stringResource(R.string.photo_unreadable)
    val reason = stringResource(failure.reason())
    // The edges stop the search only for the user or for the photo.
    if (failure.step == SearchStep.EDGE) return reason
    return stringResource(if (failure.edgeSearched) R.string.failure_edge_not_found else R.string.failure_no_edge, reason)
}

@StringRes
internal fun SearchFailure.reason(): Int = when (problem) {
    is ApiException.NoToken -> R.string.failure_no_token
    is ApiException.Unauthorized -> R.string.failure_unauthorized
    is ApiException.Refused -> R.string.failure_refused
    is ApiException.Unreachable, is ApiException.TooSlow -> R.string.failure_no_answer
    is ApiException.StillSearching -> R.string.failure_still_searching
    is ApiException.Unavailable -> if (problem.busy) R.string.failure_busy else R.string.failure_unavailable
    is ApiException.NotFound -> R.string.failure_not_received
    is ApiException.NoNode, is ApiException.CloudUnreachable, is ApiException.InvalidAnswer -> R.string.failure_invalid
}
