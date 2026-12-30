package it.artlens.mobile.photo

import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import it.artlens.mobile.ArtworkImage
import it.artlens.mobile.BadgeColors
import it.artlens.mobile.R
import it.artlens.mobile.WebLink
import it.artlens.mobile.imageRatio
import it.artlens.mobile.catalog.ArtworkCardDto
import it.artlens.mobile.history.typeLabel
import it.artlens.mobile.recognition.CaptureMode
import it.artlens.mobile.recognition.PhotoQuality

private val IMAGE_SHAPE = RoundedCornerShape(12.dp)

/** The outcome of a photo, whatever it is. */
@Composable
fun Found(result: PhotoResult) = PictureAndText({ Picture(result) }) { Answer(result) }

/** The image of the artwork, or the photo of the user when there is none. */
@Composable
private fun Picture(result: PhotoResult) {
    val image = result.card?.image
    if (image != null) {
        ArtworkImage(image, refreshes = 0, shape = IMAGE_SHAPE, creditPadding = 0.dp, fallback = { PhotoBox(result) })
    } else {
        PhotoBox(result)
    }
}

@Composable
private fun Answer(result: PhotoResult) {
    val card = result.card
    InventedNote(result)
    Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        // Also the proposal of the phone, when nobody else searched.
        val proposal = result.shownArtwork?.takeIf { result.case != ResultCase.RECOGNIZED }
        if (proposal != null) Badge(stringResource(R.string.result_not_confirmed), BadgeColors.uncertain)
        Title(if (proposal != null) stringResource(R.string.result_maybe, proposal.name) else titleOf(result))
        if (card != null) Text(stringResource(typeLabel(card.type)), color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (result.case == ResultCase.MAYBE || result.case == ResultCase.UNCERTAIN) Text(stringResource(R.string.result_no_proof))
    }
    WhoAnswered(result)
    Advice(result)
    if (card != null) Details(card)
    result.request?.let { request ->
        if (request.excluded.isNotEmpty()) Text(stringResource(R.string.result_excluded, request.excluded.joinToString { it.name }))
        if (result.search != null && result.direct == null && request.mode == CaptureMode.IMAGE_ONLY) {
            Text(stringResource(R.string.result_as_picture))
        }
    }
}

/** The photo of the user, which stays only in memory. The empty box keeps the place until it is ready. */
@Composable
fun PhotoBox(result: PhotoResult?) = Box(
    Modifier.fillMaxWidth().aspectRatio(imageRatio()).clip(IMAGE_SHAPE).background(MaterialTheme.colorScheme.surfaceVariant),
) {
    result?.thumbnail?.let {
        Image(it.asImageBitmap(), stringResource(R.string.result_your_photo), Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
    }
}

/** It says when this photo was taken with an invented position, or received an invented answer. */
@Composable
fun InventedNote(result: PhotoResult?) {
    val notes = listOfNotNull(
        R.string.history_mock.takeIf { result?.mock == true },
        R.string.history_simulated_position.takeIf { result?.simulatedPosition == true },
    )
    if (notes.isEmpty()) return
    Text(notes.map { stringResource(it) }.joinToString(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun Title(text: String) = Text(text, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)

@Composable
private fun titleOf(result: PhotoResult): String = when (result.case) {
    ResultCase.RECOGNIZED, ResultCase.MAYBE -> result.shownArtwork?.name.orEmpty()
    ResultCase.UNCERTAIN -> stringResource(R.string.result_uncertain)
    ResultCase.NOT_FOUND -> stringResource(R.string.result_unknown)
    ResultCase.NOT_SENT -> stringResource(R.string.photo_not_sent)
    ResultCase.FAILED -> stringResource(R.string.result_failed)
    ResultCase.CANCELLED -> stringResource(R.string.result_cancelled)
    ResultCase.UNREADABLE -> stringResource(R.string.photo_unreadable)
    ResultCase.WAITING -> stringResource(R.string.result_searching)
}

@Composable
private fun WhoAnswered(result: PhotoResult) {
    val search = result.search
    when (result.case) {
        ResultCase.RECOGNIZED -> {
            val by = when ((search as? SearchState.Answered)?.answer?.resolvedBy) {
                null -> R.string.result_recognized_by_phone
                "edge" -> R.string.result_recognized_by_edge
                else -> R.string.result_recognized_by_cloud
            }
            Badge(stringResource(by), BadgeColors.found)
        }
        ResultCase.MAYBE, ResultCase.UNCERTAIN, ResultCase.NOT_FOUND -> if (search is SearchState.Answered) {
            Text(stringResource(if (search.answer.resolvedBy == "edge") R.string.result_by_edge else R.string.result_by_cloud))
        }
        ResultCase.FAILED -> {
            Text(failureText((search as SearchState.Failed).failure))
            if (result.unconfirmed != null) Text(stringResource(R.string.result_by_phone))
        }
        else -> Unit
    }
}

/** How to take a better photo. The check of the quality can be wrong, so it never forbids to send it. */
@Composable
private fun Advice(result: PhotoResult) {
    val problem = result.qualityProblem
    if (problem != null) Text(stringResource(problem.label()), color = MaterialTheme.colorScheme.error)
    when (result.case) {
        ResultCase.NOT_SENT -> Text(stringResource(R.string.photo_retake_advice))
        ResultCase.MAYBE, ResultCase.UNCERTAIN, ResultCase.NOT_FOUND -> if (problem == null) Text(stringResource(R.string.result_advice))
        else -> Unit
    }
}

@StringRes
private fun PhotoQuality.Problem.label(): Int = when (this) {
    PhotoQuality.Problem.BLURRED -> R.string.photo_blurred
    PhotoQuality.Problem.TOO_DARK -> R.string.photo_too_dark
}

@Composable
private fun Details(card: ArtworkCardDto) = Column {
    card.description?.let { Text(it) }
    card.sources.forEach {
        WebLink(stringResource(R.string.result_source, it.title), it.url, MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun Badge(text: String, colors: BadgeColors) = Surface(color = colors.container, contentColor = colors.content, shape = RoundedCornerShape(8.dp)) {
    Text(text, Modifier.padding(horizontal = 12.dp, vertical = 6.dp), style = MaterialTheme.typography.labelLarge)
}
