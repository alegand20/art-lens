package it.artlens.mobile.itinerary

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import it.artlens.mobile.ActionButton
import it.artlens.mobile.ArtworkImage
import it.artlens.mobile.ArtworkText
import it.artlens.mobile.R
import it.artlens.mobile.ScreenTitle
import it.artlens.mobile.Thumbnail
import it.artlens.mobile.catalog.ArtworkCardDto
import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.history.typeLabel
import it.artlens.mobile.location.distanceM
import it.artlens.mobile.nearby.distanceOrHere

/**
 * The stops of one itinerary, with their artworks. The user can leave out the ones that do not interest them.
 *
 * @param user position, null when it is not known.
 * @param visit only one itinerary can be active at a time.
 * @param onContinue goes to the active itinerary.
 */
@Composable
fun ItineraryScreen(
    id: String,
    state: ItinerariesState,
    user: PointDto?,
    visit: VisitState,
    onOpen: () -> Unit,
    onStart: (OpenedItinerary) -> Unit,
    onContinue: () -> Unit,
    onRemove: (stopId: String) -> Unit,
    onRestore: (stopId: String) -> Unit,
    onBack: () -> Unit,
) {
    // Nothing happens when it is already open. After a restart of the app it must be asked again.
    LaunchedEffect(id) { onOpen() }
    val opened = state.opened?.takeIf { it.id == id }
    val itinerary = opened?.answer?.value
    Scaffold(
        topBar = {
            Column {
                val summary = state.offer?.itineraries?.find { it.itineraryId == id }
                val name = itinerary?.let { itineraryName(it.title, it.areaName) } ?: summary?.let { itineraryName(it.title, it.areaName) }
                ScreenTitle(name ?: stringResource(R.string.itinerary_title), onBack)
                LoadingBar(opened != null && opened.answer == null && opened.problem == null)
            }
        },
        bottomBar = { if (opened != null && itinerary != null) StartBar(id, visit, onStart = { onStart(opened) }, onContinue) },
    ) { insets ->
        // The order does not change while the user walks and reads.
        val stops = remember(itinerary, user == null) { itinerary?.stops.orEmpty().closestFirst(user) }
        LazyColumn(
            Modifier.fillMaxSize().padding(insets),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "message") {
                if (opened?.problem != null) {
                    val text = problemLabel(opened.problem, R.string.itinerary_failed)
                    if (text == R.string.itinerary_gone) Text(stringResource(text)) else Problem(text, onRetry = onOpen)
                } else if (opened != null && itinerary != null) {
                    Text(stringResource(R.string.itinerary_chosen, opened.chosenStops.size, stops.size), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.itinerary_hint), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            items(stops, key = { it.stopId }) { stop ->
                if (stop.stopId in opened?.removed.orEmpty()) {
                    OutlinedCard(Modifier.fillMaxWidth()) {
                        RemovedStop(stop, onRestore = { onRestore(stop.stopId) }, Modifier.padding(start = 12.dp, end = 4.dp))
                    }
                } else {
                    StopCard(
                        stop,
                        distanceM = user?.let { distanceM(it, stop.location) },
                        canRemove = opened?.canRemove == true,
                        state.refreshes,
                        onRemove = { onRemove(stop.stopId) },
                    )
                }
            }
        }
    }
}

/** Always visible, under the list of the stops. */
@Composable
private fun StartBar(id: String, visit: VisitState, onStart: () -> Unit, onContinue: () -> Unit) {
    val active = visit.active
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (active == null) {
            // Until the database is read, another one may be active.
            ActionButton(stringResource(R.string.visit_start), onStart, main = true, enabled = visit.loaded)
        } else {
            if (active.itinerary.itineraryId != id) Text(stringResource(R.string.visit_another, active.itinerary.title))
            ActionButton(stringResource(R.string.visit_continue), onContinue)
        }
    }
}

@Composable
private fun StopCard(stop: StopDto, distanceM: Double?, canRemove: Boolean, refreshes: Int, onRemove: () -> Unit) = OutlinedCard(Modifier.fillMaxWidth()) {
    if (!stop.isOneArtwork) {
        val style = MaterialTheme.typography.titleMedium
        Text(stop.name, Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp).semantics { heading() }, style = style)
    }
    stop.artworks.forEach { key(it.artworkId) { StopArtwork(it, refreshes) } }
    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        val grey = MaterialTheme.colorScheme.onSurfaceVariant
        Text(distanceM?.let { distanceOrHere(it) }.orEmpty(), Modifier.weight(1f), color = grey, style = MaterialTheme.typography.bodyMedium)
        TextButton(onRemove, enabled = canRemove) { Text(stringResource(R.string.itinerary_remove_stop)) }
    }
}

/** A touch shows the large image with its author, the description and the sources, as in the history. */
@Composable
private fun StopArtwork(artwork: ArtworkCardDto, refreshes: Int) {
    var open by rememberSaveable { mutableStateOf(false) }
    val action = stringResource(if (open) R.string.history_close_details else R.string.history_details)
    Row(
        Modifier.fillMaxWidth().clickable(onClickLabel = action) { open = !open }.padding(start = 12.dp, end = 12.dp, top = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Thumbnail(artwork.image, refreshes)
        Column {
            Text(artwork.name, style = MaterialTheme.typography.titleMedium)
            val style = MaterialTheme.typography.bodyMedium
            Text(stringResource(typeLabel(artwork.type)), color = MaterialTheme.colorScheme.onSurfaceVariant, style = style)
        }
    }
    if (open) {
        Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // On a wide screen the image would be taller than the screen.
            artwork.image?.let { ArtworkImage(it, refreshes, Modifier.widthIn(max = 400.dp)) }
            ArtworkText(artwork)
        }
    }
}
