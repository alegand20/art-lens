package it.artlens.mobile.itinerary

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import it.artlens.mobile.ActionButton
import it.artlens.mobile.ConfirmDialog
import it.artlens.mobile.R
import it.artlens.mobile.ScreenTitle
import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.history.HistoryViewModel
import it.artlens.mobile.isLandscape
import it.artlens.mobile.location.distanceM
import it.artlens.mobile.map.ArtworkDetails
import it.artlens.mobile.map.MapPlace
import it.artlens.mobile.map.PlaceCard
import it.artlens.mobile.map.PlacesMap
import it.artlens.mobile.nearby.ArtworkRow
import it.artlens.mobile.nearby.NearbyState
import it.artlens.mobile.nearby.PositionNotice
import it.artlens.mobile.nearby.distanceOrHere
import it.artlens.mobile.nearby.distanceText

/**
 * The active itinerary: its stops on the map, and under it their list in order, or the card of one of them. Everything is
 * saved on the phone. No lines between the stops, because they would cross the buildings: "Indicazioni" knows the streets.
 *
 * @param active null until the database is read.
 * @param mockData see [photographed].
 * @param onClosed the itinerary is over. True when some artworks were seen, so the history has something to show.
 */
@Composable
fun VisitScreen(
    active: Visit?,
    nearby: NearbyState,
    mockData: Boolean,
    canTakePhotos: Boolean,
    actions: VisitViewModel,
    onPermission: () -> Unit,
    onCamera: () -> Unit,
    onBack: () -> Unit,
    onClosed: (seen: Boolean) -> Unit,
    history: HistoryViewModel = viewModel(),
) {
    val entries = history.state.collectAsStateWithLifecycle().value.items
    val fakePosition = nearby.testPlace != null
    val visit = remember(active, entries, fakePosition, mockData) {
        if (entries == null) null else active?.run { copy(photoIds = photographed(entries, fakePosition, mockData)) }
    }
    var shownId by rememberSaveable { mutableStateOf<String?>(null) }
    // A removed stop is not on the map any more.
    val shown = visit?.stops?.find { it.stopId == shownId }
    val list = rememberLazyListState()
    BackHandler(enabled = shown != null) { shownId = null }
    Scaffold(
        topBar = {
            val name = visit?.itinerary?.let { itineraryName(it.title, it.areaName) } ?: stringResource(R.string.itinerary_title)
            ScreenTitle(name, onBack = { if (shown != null) shownId = null else onBack() })
        },
    ) { insets ->
        if (visit == null) return@Scaffold
        val user = nearby.area?.center
        val moment = VisitMoment(nearby.area, visit.photoIds)
        // The last ones of the list are in front of the others on the map: there must be the next stop to see.
        val places = remember(visit) { visit.stops.map { it.toPlace(visit) }.reversed().sortedByDescending { it.found } }
        val map: @Composable (Modifier) -> Unit = {
            PlacesMap(
                user,
                nearby.heading,
                places,
                onRadar = places,
                shown = shown?.toPlace(visit),
                details = { place -> stopState(place.found, place.location, user) },
                onOpen = { id -> shownId = id },
                it,
                overview = true,
            )
        }
        val below: @Composable (Modifier) -> Unit = {
            if (shown == null) {
                StopList(visit, moment, nearby, list, actions, onPermission, onOpen = { stop -> shownId = stop.stopId }, onClosed, it)
            } else {
                StopPage(shown, visit, moment, actions, canTakePhotos, onCamera, it)
            }
        }
        val screen = Modifier.fillMaxSize().padding(insets)
        if (isLandscape()) {
            Row(screen) {
                map(Modifier.weight(1f))
                below(Modifier.weight(1f))
            }
        } else {
            Column(screen) {
                map(Modifier.weight(1f))
                below(Modifier.weight(if (shown == null) 1f else 2f))
            }
        }
    }
}

@Composable
private fun StopList(
    visit: Visit,
    moment: VisitMoment,
    nearby: NearbyState,
    list: LazyListState,
    actions: VisitViewModel,
    onPermission: () -> Unit,
    onOpen: (StopDto) -> Unit,
    onClosed: (seen: Boolean) -> Unit,
    modifier: Modifier,
) {
    val user = nearby.area?.center
    var askedForOrder by remember { mutableStateOf(false) }
    LazyColumn(modifier.fillMaxSize(), list, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
        item(key = "length") {
            // Without stops to see there is no tour.
            if (!visit.allSeen) {
                FlowRow(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
                    val length = visit.lengthM?.let { distanceText(it, LocalConfiguration.current.locales[0]) }
                    val text = if (length != null) stringResource(R.string.visit_length, length) else stringResource(R.string.visit_no_order)
                    Text(text, Modifier.padding(end = 10.dp), style = MaterialTheme.typography.titleMedium)
                    val onReorder = { if (user != null) actions.reorder(moment) else askedForOrder = true }
                    TextButton(onReorder) { Text(stringResource(R.string.visit_reorder)) }
                }
                // The order already there is good also without a position, until the user asks for another one.
                if (user == null && (visit.lengthM == null || askedForOrder)) {
                    PositionNotice(nearby.position, onPermission, R.string.visit_no_permission)
                }
            }
            Text(progress(visit), Modifier.padding(top = if (visit.allSeen) 12.dp else 0.dp, bottom = 10.dp))
        }
        items(visit.stops, key = { it.stopId }) { stop ->
            Column(Modifier.animateItem()) {
                HorizontalDivider()
                val seen = visit.seenIn(stop)
                val artworks = when {
                    stop.artworks.size == 1 -> null
                    seen == 0 -> stringResource(R.string.stop_artworks, stop.artworks.size)
                    else -> stringResource(R.string.stop_progress, seen, stop.artworks.size)
                }
                val details = listOfNotNull(artworks, user?.let { distanceOrHere(distanceM(it, stop.location)) }).joinToString()
                ArtworkRow(stop.name, visit.isSeen(stop), details, onOpen = { onOpen(stop) }, number = visit.numberOf(stop))
            }
        }
        items(visit.removedStops, key = { it.stopId }) { stop ->
            Column(Modifier.animateItem()) {
                HorizontalDivider()
                RemovedStop(stop, onRestore = { actions.restore(stop.stopId, moment) })
            }
        }
        item(key = "return") {
            HorizontalDivider()
            if (!visit.allSeen) {
                Row(
                    Modifier.fillMaxWidth().toggleable(visit.returns, role = Role.Switch) { actions.setReturns(it, moment) }
                        .heightIn(min = 56.dp),
                    Arrangement.spacedBy(12.dp),
                    Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.visit_return), Modifier.weight(1f))
                    Switch(visit.returns, onCheckedChange = null)
                }
            }
        }
        item(key = "end") { EndButtons(visit, actions, onClosed) }
    }
}

/** Two ways to end the itinerary, each with its question. */
@Composable
private fun EndButtons(visit: Visit, actions: VisitViewModel, onClosed: (seen: Boolean) -> Unit) {
    var concluding by rememberSaveable { mutableStateOf(false) }
    var abandoning by rememberSaveable { mutableStateOf(false) }
    Row(Modifier.padding(vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
        ActionButton(stringResource(R.string.visit_abandon), { abandoning = true }, Modifier.weight(1f))
        ActionButton(stringResource(R.string.visit_conclude), { concluding = true }, Modifier.weight(1f), main = true)
    }
    if (concluding) {
        ConfirmDialog(
            question = stringResource(R.string.visit_conclude_question),
            explanation = progress(visit) + "\n\n" + stringResource(R.string.visit_conclude_explanation),
            action = stringResource(R.string.visit_conclude),
            onConfirm = {
                actions.conclude(visit.photoIds)
                onClosed(visit.seenIds.isNotEmpty())
            },
            onCancel = { concluding = false },
        )
    }
    if (abandoning) {
        ConfirmDialog(
            question = stringResource(R.string.visit_abandon_question),
            explanation = stringResource(R.string.visit_abandon_explanation),
            action = stringResource(R.string.visit_abandon),
            onConfirm = {
                actions.abandon()
                onClosed(false)
            },
            onCancel = { abandoning = false },
        )
    }
}

/** Such as "Artworks seen: 2 of 5". */
@Composable
private fun progress(visit: Visit): String = stringResource(R.string.visit_progress, visit.seenIds.size, visit.artworkCount)

/** It stays there, so that a wrong touch is easy to undo. */
@Composable
internal fun RemovedStop(stop: StopDto, onRestore: () -> Unit, modifier: Modifier = Modifier) =
    Row(modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        val grey = MaterialTheme.colorScheme.onSurfaceVariant
        Text(stop.name, Modifier.weight(1f).padding(vertical = 8.dp), color = grey, textDecoration = TextDecoration.LineThrough)
        TextButton(onRestore) { Text(stringResource(R.string.itinerary_restore_stop)) }
    }

/** Everything about one stop. It has no network to wait for, except the images never seen before. */
@Composable
private fun StopPage(
    stop: StopDto,
    visit: Visit,
    moment: VisitMoment,
    actions: VisitViewModel,
    canTakePhotos: Boolean,
    onCamera: () -> Unit,
    modifier: Modifier,
) {
    val place = stop.toPlace(visit)
    val photo = if (stop.artworks.size == 1) R.string.artwork_photograph else R.string.camera_open
    PlaceCard(place, stopState(place.found, stop.location, moment.area?.center), canTakePhotos, onCamera, modifier, photo) {
        stop.artworks.forEach { artwork ->
            if (!stop.isOneArtwork) Text(artwork.name, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            SeenMark(artwork.artworkId, visit) { seen -> actions.setSeen(artwork.artworkId, seen, moment) }
            ArtworkDetails(artwork)
        }
        if (!place.found) {
            TextButton({ actions.remove(stop.stopId, moment) }, enabled = visit.canRemove) {
                Text(stringResource(R.string.itinerary_remove_stop))
            }
        }
    }
}

/** "L'ho vista", and a second touch removes it. A photo cannot be removed here: its entry is in the history. */
@Composable
private fun SeenMark(artworkId: String, visit: Visit, onSeen: (Boolean) -> Unit) {
    if (artworkId in visit.photoIds) {
        Text(stringResource(R.string.visit_photographed), color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    val seen = artworkId in visit.seenIds
    FilterChip(
        seen,
        onClick = { onSeen(!seen) },
        label = { Text(stringResource(R.string.visit_mark), style = MaterialTheme.typography.titleSmall) },
        leadingIcon = if (seen) ({ Icon(painterResource(R.drawable.check), contentDescription = null, Modifier.size(18.dp)) }) else null,
    )
}

private fun StopDto.toPlace(visit: Visit) = MapPlace(stopId, name, location, visit.isSeen(this), visit.numberOf(this))

/** Such as "to see, 107 m". */
@Composable
private fun stopState(seen: Boolean, place: PointDto, user: PointDto?): String =
    listOfNotNull(stringResource(if (seen) R.string.stop_seen else R.string.stop_to_see), user?.let { distanceOrHere(distanceM(it, place)) })
        .joinToString()
