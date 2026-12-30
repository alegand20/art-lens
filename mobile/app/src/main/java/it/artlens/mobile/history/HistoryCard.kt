package it.artlens.mobile.history

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import it.artlens.mobile.ActionButton
import it.artlens.mobile.ArtworkImage
import it.artlens.mobile.ArtworkText
import it.artlens.mobile.IMAGE_SHAPE
import it.artlens.mobile.InventedNote
import it.artlens.mobile.R
import it.artlens.mobile.WebPicture
import it.artlens.mobile.catalog.WebImageDto
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * One artwork of the history. A touch shows the large image with its author, the description, the sources and
 * "remove".
 */
@Composable
fun HistoryCard(item: HistoryItem, refreshes: Int, onShowOnMap: () -> Unit, onRemove: () -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    OutlinedCard(Modifier.fillMaxWidth()) {
        val action = stringResource(if (open) R.string.history_close_details else R.string.history_details)
        Row(
            Modifier.fillMaxWidth().clickable(onClickLabel = action) { open = !open }.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Thumbnail(item.entry.artwork.image, refreshes)
            Summary(item)
        }
        if (open) Details(item, refreshes, onShowOnMap, onRemove)
    }
}

/** Without author and license because of its size: they are under the large image. */
@Composable
private fun Thumbnail(image: WebImageDto?, refreshes: Int) = Box(
    Modifier.size(72.dp).clip(IMAGE_SHAPE).background(MaterialTheme.colorScheme.surfaceVariant),
    contentAlignment = Alignment.Center,
) {
    // It remains visible when there is no image, or when it does not arrive.
    Icon(painterResource(R.drawable.gallery), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    image?.let { WebPicture(it.url, refreshes, Modifier.fillMaxSize()) }
}

@Composable
private fun Summary(item: HistoryItem) = Column {
    val entry = item.entry
    val name = entry.artwork.name
    val grey = MaterialTheme.colorScheme.onSurfaceVariant
    val small = MaterialTheme.typography.bodyMedium
    InventedNote(item.mock, item.simulatedPosition)
    Text(if (entry.confirmed) name else stringResource(R.string.result_maybe, name), style = MaterialTheme.typography.titleMedium)
    Text("${stringResource(typeLabel(entry.artwork.type))}, ${localTime(item.recognizedAt)}", color = grey, style = small)
    Text(
        stringResource(foundLabel(entry)),
        color = grey,
        style = small,
    )
    when (item.state) {
        HistoryState.TO_SEND -> Text(stringResource(R.string.history_to_send), color = grey, style = small)
        HistoryState.REFUSED -> Text(stringResource(R.string.history_refused), color = grey, style = small)
        HistoryState.SENT, HistoryState.TO_REMOVE -> Unit
    }
}

@Composable
private fun Details(item: HistoryItem, refreshes: Int, onShowOnMap: () -> Unit, onRemove: () -> Unit) = Column(
    Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
) {
    val entry = item.entry
    // On a wide screen the image would be taller than the screen.
    entry.artwork.image?.let { ArtworkImage(it, refreshes, Modifier.widthIn(max = 400.dp)) }
    ArtworkText(entry.artwork)
    if (!entry.confirmed) Text(stringResource(answeredByLabel(entry.resolvedBy)))
    whereLabel(entry)?.let { Text(stringResource(it)) }
    // As in the result: a "Forse è…" is not shown as a place where the user has been.
    if (entry.confirmed && entry.artwork.location != null) ActionButton(stringResource(R.string.show_on_map), onShowOnMap)
    ActionButton(stringResource(R.string.history_remove), onRemove)
}

/** In the language of the app, which can change while the process is alive. */
@Composable
private fun localTime(time: Instant): String =
    DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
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

/** How the artwork was found. */
@StringRes
internal fun foundLabel(entry: HistoryEntryDto): Int = when {
    !entry.confirmed -> R.string.result_not_confirmed
    entry.markedByHand -> R.string.history_seen
    entry.resolvedBy == "mobile" -> R.string.history_found_by_phone
    entry.resolvedBy == "edge" -> R.string.history_found_by_edge
    else -> R.string.history_found_by_cloud
}

/** What must be known about the place, null when there is nothing to say. */
@StringRes
internal fun whereLabel(entry: HistoryEntryDto): Int? = when {
    entry.markedByHand -> if (entry.seenLive) R.string.history_marked else R.string.history_marked_away
    entry.seenLive -> null
    else -> R.string.history_not_live
}

/** For the artworks that nobody confirmed: they were not "found". */
@StringRes
internal fun answeredByLabel(resolvedBy: String): Int = when (resolvedBy) {
    "mobile" -> R.string.result_by_phone
    "edge" -> R.string.result_by_edge
    else -> R.string.result_by_cloud
}
