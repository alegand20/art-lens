package it.artlens.mobile.map

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import it.artlens.mobile.R
import it.artlens.mobile.ScreenTitle
import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.history.HistoryViewModel
import it.artlens.mobile.isLandscape
import it.artlens.mobile.location.distanceM
import it.artlens.mobile.nearby.ArtworkRow
import it.artlens.mobile.nearby.NearbyList
import it.artlens.mobile.nearby.NearbyState
import it.artlens.mobile.nearby.distanceOrHere
import it.artlens.mobile.photo.PhotoUiState

/** The first screen: the map, and under it the known artworks around the user. */
@Composable
fun MapScreen(
    state: NearbyState,
    photos: PhotoUiState,
    mockData: Boolean,
    onPermission: () -> Unit,
    onRefresh: () -> Unit,
    onLastPhoto: () -> Unit,
    onProfile: () -> Unit,
    history: HistoryViewModel = viewModel(),
) {
    val entries = history.state.collectAsStateWithLifecycle().value.items
    LaunchedEffect(history) { history.refreshFirstTime() }
    val fakePosition = state.testPlace != null
    val found = remember(entries, fakePosition, mockData) { entries.orEmpty().foundArtworks(fakePosition, mockData) }
    val artworks = remember(state.mapCards, state.catalog, found) {
        mapArtworks(state.mapCards?.cards.orEmpty() + state.catalog?.cards.orEmpty(), found)
    }
    var touchedIds by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val touched = touchedIds.mapNotNull { id -> artworks.find { it.card.artworkId == id } }
    BackHandler(enabled = touched.isNotEmpty()) { touchedIds = emptyList() }

    Scaffold(
        topBar = {
            ScreenTitle(stringResource(R.string.app_name)) {
                IconButton(onProfile) { Icon(painterResource(R.drawable.person), stringResource(R.string.profile_title)) }
            }
        },
    ) { insets ->
        val map: @Composable (Modifier) -> Unit = {
            BoxWithConstraints(it) {
                StreetMap(state.area?.center, state.heading, artworks, onTouch = { ids -> touchedIds = ids }, Modifier.fillMaxSize())
                if (touched.isNotEmpty()) TouchedArtworks(touched, state.area?.center, maxHeight / 2, onClose = { touchedIds = emptyList() })
            }
        }
        val foundIds = remember(found) { found.mapTo(HashSet()) { it.artworkId } }
        val list: @Composable (Modifier) -> Unit = { NearbyList(state, foundIds, photos, onPermission, onRefresh, onLastPhoto, it) }
        val screen = Modifier.fillMaxSize().padding(insets)
        if (isLandscape()) {
            Row(screen) {
                map(Modifier.weight(1f))
                list(Modifier.weight(1f))
            }
        } else {
            Column(screen) {
                map(Modifier.weight(2f))
                list(Modifier.weight(1f))
            }
        }
    }
}

/** Over the map. A touch confirms nothing: only a photo does. */
@Composable
private fun BoxScope.TouchedArtworks(artworks: List<MapArtwork>, user: PointDto?, maxHeight: Dp, onClose: () -> Unit) = Surface(
    Modifier.align(Alignment.TopCenter).padding(8.dp).fillMaxWidth(),
    shape = MaterialTheme.shapes.medium,
    shadowElevation = 4.dp,
) {
    Row {
        Column(Modifier.weight(1f).heightIn(max = maxHeight).verticalScroll(rememberScrollState()).padding(start = 12.dp)) {
            artworks.forEachIndexed { index, artwork ->
                if (index > 0) HorizontalDivider()
                val state = stringResource(if (artwork.found) R.string.artwork_found else R.string.artwork_to_find)
                val distance = user?.let { distanceOrHere(distanceM(it, artwork.location)) }
                ArtworkRow(artwork.card.name, artwork.found, listOfNotNull(state, distance).joinToString())
            }
        }
        IconButton(onClose) { Icon(painterResource(R.drawable.close), stringResource(R.string.close)) }
    }
}
