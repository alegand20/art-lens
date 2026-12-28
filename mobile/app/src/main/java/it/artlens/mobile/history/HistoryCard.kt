package it.artlens.mobile.history

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import it.artlens.mobile.ActionButton
import it.artlens.mobile.ArtworkImage
import it.artlens.mobile.R
import it.artlens.mobile.WebLink
import it.artlens.mobile.catalog.ArtworkCardDto
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** One artwork of the history. Description and sources are shown on request, to keep the list short. */
@Composable
fun HistoryCard(item: HistoryItem, refreshes: Int, onRemove: () -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    val artwork = item.entry.artwork
    Card(Modifier.fillMaxWidth()) {
        artwork.image?.let { ArtworkImage(it, refreshes) }
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Summary(item)
            if (open) Details(artwork)
            Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (artwork.description != null || artwork.sources.isNotEmpty()) {
                    val text = if (open) R.string.history_close_details else R.string.history_details
                    ActionButton(stringResource(text), { open = !open }, Modifier.weight(1f))
                }
                ActionButton(stringResource(R.string.history_remove), onRemove, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun Summary(item: HistoryItem) {
    val entry = item.entry
    val small = MaterialTheme.typography.bodySmall
    val red = MaterialTheme.colorScheme.error
    if (item.mock) Text(stringResource(R.string.history_mock), color = red, style = small)
    if (item.simulatedPosition) Text(stringResource(R.string.history_simulated_position), color = red, style = small)
    val name = entry.artwork.name
    Text(
        if (entry.status == "recognized") name else stringResource(R.string.history_not_confirmed, name),
        style = MaterialTheme.typography.titleMedium,
    )
    Text(stringResource(typeLabel(entry.artwork.type)))
    Text(localTime(item.recognizedAt), style = small)
    Text(stringResource(foundByLabel(entry.resolvedBy)), style = small)
    if (entry.mode != "on_site") Text(stringResource(R.string.history_not_a_visit), style = small)
    when (item.state) {
        HistoryState.TO_SEND -> Text(stringResource(R.string.history_to_send), style = small)
        HistoryState.REFUSED -> Text(stringResource(R.string.history_refused), style = small)
        HistoryState.SENT, HistoryState.TO_REMOVE -> Unit
    }
}

@Composable
private fun Details(artwork: ArtworkCardDto) {
    artwork.description?.let { Text(it, Modifier.padding(top = 8.dp)) }
    if (artwork.sources.isEmpty()) return
    Text(stringResource(R.string.history_sources), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall)
    artwork.sources.forEach { WebLink(it.title, it.url, MaterialTheme.typography.bodyMedium) }
}

/** In the language of the app, which can change while the process is alive. */
@Composable
private fun localTime(time: Instant): String =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
        .withLocale(LocalConfiguration.current.locales[0])
        .format(time.atZone(ZoneId.systemDefault()))

/** The types of the contract. A new one is shown as "other" by an old app. */
@StringRes
internal fun typeLabel(type: String): Int = when (type) {
    "monument" -> R.string.type_monument
    "statue" -> R.string.type_statue
    "fountain" -> R.string.type_fountain
    "painting" -> R.string.type_painting
    "building" -> R.string.type_building
    else -> R.string.type_other
}

@StringRes
internal fun foundByLabel(resolvedBy: String): Int = when (resolvedBy) {
    "mobile" -> R.string.history_found_by_phone
    "edge" -> R.string.history_found_by_edge
    else -> R.string.history_found_by_cloud
}
