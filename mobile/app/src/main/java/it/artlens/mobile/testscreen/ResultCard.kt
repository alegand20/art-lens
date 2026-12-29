package it.artlens.mobile.testscreen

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
import it.artlens.mobile.recognition.CaptureMode
import it.artlens.mobile.recognition.LocalDecision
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

/** First the answer that counts, then the buttons, last the numbers of the phone. */
@Composable
fun ResultCard(result: PhotoResult, actions: ResultActions) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                result.thumbnail?.let {
                    Image(it.asImageBitmap(), contentDescription = "Foto ${result.number}", Modifier.size(96.dp))
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Foto ${result.number}", style = MaterialTheme.typography.bodySmall)
                    Headline(result)
                }
            }
            result.qualityProblem?.let { QualityAdvice(it, result.search) }
            (result.search as? SearchState.Answered)?.let { AnswerDetails(it) }
            result.request?.let { request ->
                if (request.excluded.isNotEmpty()) Text("Hai escluso: ${request.excluded.joinToString { it.name }}")
                if (result.search != null && result.direct == null && request.mode == CaptureMode.IMAGE_ONLY) {
                    Text("Mandata come foto di un'immagine, senza posizione")
                }
            }
            Buttons(result, actions)
            PhoneDetails(result)
        }
    }
}

@Composable
private fun Headline(result: PhotoResult) {
    val red = MaterialTheme.colorScheme.error
    val style = MaterialTheme.typography.titleMedium
    when (val search = result.search) {
        null -> when {
            result.error != null -> Text("Errore: ${result.error}", color = red, style = style)
            result.report?.recognized != null -> Text(result.report.recognized!!.name, style = style)
            // Only for a moment, before the photo is sent.
            else -> Text("Il telefono non è sicuro", style = style)
        }
        SearchState.Paused -> Text(stringResource(R.string.photo_not_sent), style = style)
        is SearchState.Running -> {
            val text = when (search.step) {
                SearchStep.EDGE -> "Cerco sull'edge…"
                SearchStep.CLOUD -> "Cerco nel cloud…"
                SearchStep.WAITING_FOR_CLOUD -> "Il cloud sta cercando, può volerci un po'…"
            }
            Text(text, style = style)
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        SearchState.Cancelled -> Text("Ricerca annullata", style = style)
        is SearchState.Failed -> {
            val unconfirmed = result.unconfirmed
            if (unconfirmed != null) Text("Forse è ${unconfirmed.name}, non confermato", style = style)
            Text(
                "Ricerca non completata: ${search.reason}",
                color = red,
                style = if (unconfirmed != null) MaterialTheme.typography.bodyMedium else style,
            )
        }
        is SearchState.Answered -> {
            if (search.answer.mock) {
                Text(if (search.answer.resolvedBy == "cloud") "CLOUD FINTO: risposta inventata" else "EDGE FINTO: risposta inventata", color = red)
            }
            Text(search.answer.outcome.text(), style = style)
        }
    }
}

private fun SearchAnswer.Outcome.text(): String = when (this) {
    is SearchAnswer.Recognized -> artwork.name
    is SearchAnswer.Uncertain -> artwork?.let { "Forse è ${it.name}, ma non è sicuro" } ?: "Risultato incerto"
    SearchAnswer.Unknown -> "Opera non trovata"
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
private fun AnswerDetails(search: SearchState.Answered) {
    val artwork = search.answer.outcome.artwork
    artwork?.description?.let { Text(it) }
    if (!artwork?.sources.isNullOrEmpty()) {
        Text("Fonte: ${artwork.sources.joinToString { it.title }}", style = MaterialTheme.typography.bodySmall)
    }
    Text(
        "Ha risposto: ${search.answer.resolvedBy}, in ${search.time.inWholeMilliseconds} ms",
        style = MaterialTheme.typography.bodySmall,
    )
}

@Composable
private fun Buttons(result: PhotoResult, actions: ResultActions) {
    val search = result.search
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (search is SearchState.Running) {
            ActionButton("Annulla", { actions.onCancel(result.number) })
            return@Column
        }
        if (search == SearchState.Paused) {
            ActionButton(stringResource(R.string.photo_retake), actions.onRetake, main = true)
            ActionButton(stringResource(R.string.photo_send_anyway), { actions.onRetry(result.number) })
            return@Column
        }
        if (search == SearchState.Cancelled || (search is SearchState.Failed && search.canRetry)) {
            ActionButton("Riprova", { actions.onRetry(result.number) }, main = true)
        }
        if (result.shownArtwork != null) {
            ActionButton("Non è quest'opera", { actions.onRefuse(result.number) })
        }
        if (result.request?.mode == CaptureMode.ON_SITE) {
            ActionButton("Era la foto di un'immagine", { actions.onPicture(result.number) })
        }
    }
}

@Composable
private fun PhoneDetails(result: PhotoResult) {
    val style = MaterialTheme.typography.bodySmall
    if (result.simulatedPosition) Text("Posizione finta", color = MaterialTheme.colorScheme.error, style = style)
    result.quality?.let {
        val sharpness = it.sharpness?.let { value -> "%.2f".format(value) } ?: "non misurabile"
        Text("Nitidezza: $sharpness (minimo ${"%.2f".format(PhotoQuality.MIN_SHARPNESS)}), luce: ${it.light} (minimo ${PhotoQuality.MIN_LIGHT})", style = style)
    }
    result.direct?.let { Text("Sul telefono: nessun confronto, ${it.text()}", style = style) }
    result.report?.let { report ->
        Text("Sul telefono: ${report.outcomeText()}", style = style)
        report.ranking.take(2).forEachIndexed { index, artwork ->
            Text("${index + 1}. ${artwork.name}: somiglianza ${"%.2f".format(artwork.similarity)}", style = style)
        }
        Text(
            "${report.totalTime.inWholeMilliseconds} ms in totale, di cui ${report.embedTime.inWholeMilliseconds} per il modello",
            style = style,
        )
    }
}

private fun DirectToEdge.text(): String = when (this) {
    DirectToEdge.PICTURE -> "foto di un'immagine"
    DirectToEdge.GALLERY -> "foto della galleria"
    DirectToEdge.NO_POSITION -> "posizione non disponibile"
    DirectToEdge.NOTHING_NEARBY -> "nessuna opera del catalogo vicina a te"
    DirectToEdge.OTHER_MODEL -> "vettori di un altro modello"
}

private fun PhotoReport.outcomeText(): String = when (val outcome = decision) {
    is LocalDecision.Recognized -> "riconosciuta, ${ranking.first().name}"
    is LocalDecision.AskEdge -> when (outcome.reason) {
        LocalDecision.Reason.NO_CANDIDATES -> "nessun candidato"
        LocalDecision.Reason.WEAK_MATCH -> "somiglianza debole"
        LocalDecision.Reason.AMBIGUOUS -> "due opere simili"
        LocalDecision.Reason.INCOMPLETE_LIST -> "sopra le soglie, ma qui vicino ci sono altre opere"
    }
}
