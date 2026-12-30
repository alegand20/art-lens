package it.artlens.mobile.photo

import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import it.artlens.mobile.ActionButton
import it.artlens.mobile.R
import it.artlens.mobile.WebLink
import it.artlens.mobile.recognition.CaptureMode
import it.artlens.mobile.recognition.PhotoQuality
import it.artlens.mobile.search.SearchAnswer
import it.artlens.mobile.search.SearchStep

class ResultActions(
    val onCancel: (Int) -> Unit,
    val onRetry: (Int) -> Unit,
    val onRefuse: (Int) -> Unit,
    val onPicture: (Int) -> Unit,
    val onRetake: () -> Unit,
)

/** First the answer that counts, then the buttons. The measures are in the test tools. */
@Composable
fun ResultCard(result: PhotoResult, showNumber: Boolean, actions: ResultActions) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                result.thumbnail?.let {
                    Image(it.asImageBitmap(), stringResource(R.string.result_photo, result.number), Modifier.size(96.dp))
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (showNumber) Text(stringResource(R.string.result_photo, result.number), style = MaterialTheme.typography.bodySmall)
                    Invented(result)
                    Headline(result)
                }
            }
            result.qualityProblem?.let { QualityAdvice(it, result.search) }
            AnswerDetails(result)
            result.request?.let { request ->
                if (request.excluded.isNotEmpty()) {
                    Text(stringResource(R.string.result_excluded, request.excluded.joinToString { it.name }))
                }
                if (result.search != null && result.direct == null && request.mode == CaptureMode.IMAGE_ONLY) {
                    Text(stringResource(R.string.result_as_picture))
                }
            }
            Buttons(result, actions)
        }
    }
}

/** It says when this photo was taken with an invented position, or received an invented answer. */
@Composable
private fun Invented(result: PhotoResult) {
    val search = result.search
    val mock = if (search is SearchState.Answered) search.answer.mock else result.shownArtwork != null && result.report?.mock == true
    val red = MaterialTheme.colorScheme.error
    if (mock) Text(stringResource(R.string.history_mock), color = red, style = MaterialTheme.typography.bodySmall)
    if (result.simulatedPosition) {
        Text(stringResource(R.string.history_simulated_position), color = red, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun Headline(result: PhotoResult) {
    val style = MaterialTheme.typography.titleMedium
    when (val search = result.search) {
        null -> when {
            result.unreadable -> Text(stringResource(R.string.photo_unreadable), color = MaterialTheme.colorScheme.error, style = style)
            result.report?.recognized != null -> Text(result.report.recognized!!.name, style = style)
            // Only for a moment, before the photo is sent.
            else -> Text(stringResource(R.string.result_phone_not_sure), style = style)
        }
        SearchState.Paused -> Text(stringResource(R.string.photo_not_sent), style = style)
        is SearchState.Running -> {
            Text(stringResource(search.step.label()), style = style)
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        SearchState.Cancelled -> Text(stringResource(R.string.result_cancelled), style = style)
        is SearchState.Failed -> {
            result.unconfirmed?.let { Text(stringResource(R.string.history_not_confirmed, it.name), style = style) }
            Text(stringResource(R.string.result_failed), color = MaterialTheme.colorScheme.error, style = style)
            Text(failureText(search.failure))
        }
        is SearchState.Answered -> Text(outcomeText(search.answer.outcome), style = style)
    }
}

@StringRes
private fun SearchStep.label(): Int = when (this) {
    SearchStep.EDGE -> R.string.result_step_edge
    SearchStep.CLOUD -> R.string.result_step_cloud
    SearchStep.WAITING_FOR_CLOUD -> R.string.result_step_waiting
}

@Composable
private fun outcomeText(outcome: SearchAnswer.Outcome): String = when (outcome) {
    is SearchAnswer.Recognized -> outcome.artwork.name
    is SearchAnswer.Uncertain ->
        outcome.artwork?.let { stringResource(R.string.history_not_confirmed, it.name) } ?: stringResource(R.string.result_uncertain)
    SearchAnswer.Unknown -> stringResource(R.string.result_unknown)
}

/** The check can be wrong, so it never forbids to send the photo. */
@Composable
private fun QualityAdvice(problem: PhotoQuality.Problem, search: SearchState?) {
    val text = when (problem) {
        PhotoQuality.Problem.BLURRED -> R.string.photo_blurred
        PhotoQuality.Problem.TOO_DARK -> R.string.photo_too_dark
    }
    Text(stringResource(text), color = MaterialTheme.colorScheme.error)
    if (search == SearchState.Paused) Text(stringResource(R.string.photo_retake_advice))
}

@Composable
private fun AnswerDetails(result: PhotoResult) {
    val search = result.search
    val answeredBy = when {
        search is SearchState.Answered -> if (search.answer.resolvedBy == "edge") R.string.result_by_edge else R.string.result_by_cloud
        result.shownArtwork != null && search == null -> R.string.result_by_phone
        else -> return
    }
    val artwork = if (search is SearchState.Answered) search.answer.outcome.artwork else result.report?.bestCard
    artwork?.description?.let { Text(it) }
    artwork?.sources.orEmpty().forEach { WebLink(it.title, it.url, MaterialTheme.typography.bodyMedium) }
    Text(stringResource(answeredBy), style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun Buttons(result: PhotoResult, actions: ResultActions) {
    val search = result.search
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (search is SearchState.Running) {
            ActionButton(stringResource(R.string.cancel), { actions.onCancel(result.number) })
            return@Column
        }
        if (search == SearchState.Paused) {
            ActionButton(stringResource(R.string.photo_retake), actions.onRetake, main = true)
            ActionButton(stringResource(R.string.photo_send_anyway), { actions.onRetry(result.number) })
            return@Column
        }
        if (search == SearchState.Cancelled || (search is SearchState.Failed && search.canRetry)) {
            ActionButton(stringResource(R.string.retry), { actions.onRetry(result.number) }, main = true)
        }
        if (result.shownArtwork != null) {
            ActionButton(stringResource(R.string.result_refuse), { actions.onRefuse(result.number) })
        }
        if (result.request?.mode == CaptureMode.ON_SITE) {
            ActionButton(stringResource(R.string.result_was_picture), { actions.onPicture(result.number) })
        }
    }
}
