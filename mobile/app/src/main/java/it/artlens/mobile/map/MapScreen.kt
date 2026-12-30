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
import it.artlens.mobile.catalog.ArtworkCardDto
import it.artlens.mobile.catalog.ArtworkDto
import it.artlens.mobile.history.HistoryViewModel
import it.artlens.mobile.isLandscape
import it.artlens.mobile.location.distanceM
import it.artlens.mobile.nearby.ArtworkRow
import it.artlens.mobile.nearby.NearbyList
import it.artlens.mobile.nearby.NearbyState
import it.artlens.mobile.photo.PhotoUiState

/**
 * The first screen: the map, and under it the known artworks around the user, or the card of one artwork.
 *
 * @param shownCard the artwork to show, null for the ones around the user.
 * @param onArtwork the user wants to see this one.
 * @param onBack closes the card.
 */
@Composable
fun MapScreen(
    state: NearbyState,
    photos: PhotoUiState,
    mockData: Boolean,
    shownCard: ArtworkCardDto?,
    onArtwork: (ArtworkCardDto) -> Unit,
    onBack: () -> Unit,
    onCamera: () -> Unit,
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
    val artworks = remember(state.mapCards, state.catalog, found, shownCard) {
        mapArtworks(state.mapCards?.cards.orEmpty() + state.catalog?.cards.orEmpty(), found, shownCard)
    }
    val shown = shownCard?.let { card -> artworks.find { it.card.artworkId == card.artworkId } }
    val user = state.area?.center
    // The same artworks of the list, which are saved on the phone.
    val nearIds = state.artworks.orEmpty().mapTo(HashSet()) { it.card.artworkId }
    val onRadar = artworks.filter { it.card.artworkId in nearIds || it === shown }
    val distance = { artwork: MapArtwork -> user?.let { distanceM(it, artwork.location) } }
    var touchedIds by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val touched = touchedIds.mapNotNull { id -> artworks.find { it.card.artworkId == id } }
    BackHandler(enabled = touched.isNotEmpty()) { touchedIds = emptyList() }
    val openCard = { artwork: ArtworkCardDto ->
        touchedIds = emptyList()
        onArtwork(artwork)
    }

    Scaffold(
        topBar = {
            if (shown != null) {
                ScreenTitle(stringResource(R.string.artwork_title), onBack)
            } else {
                ScreenTitle(stringResource(R.string.app_name)) {
                    IconButton(onProfile) { Icon(painterResource(R.drawable.person), stringResource(R.string.profile_title)) }
                }
            }
        },
    ) { insets ->
        val map: @Composable (Modifier) -> Unit = {
            BoxWithConstraints(it) {
                val onTouch = { ids: List<String> ->
                    val only = artworks.find { artwork -> artwork.card.artworkId == ids.singleOrNull() }
                    if (only != null) openCard(only.card) else touchedIds = ids
                }
                val radar: (@Composable (Modifier) -> Unit)? = user?.let { center ->
                    { modifier -> Radar(center, state.heading, onRadar, shown, onTouch, modifier) }
                }
                StreetMap(user, state.heading, artworks, shown, onTouch, radar, Modifier.fillMaxSize())
                if (touched.isNotEmpty()) {
                    // All of it when it is small, because of the card below.
                    val height = if (shown == null) maxHeight / 2 else maxHeight - 16.dp
                    TouchedArtworks(
                        touched,
                        distance,
                        height,
                        onOpen = { artwork -> openCard(artwork.card) },
                        onClose = { touchedIds = emptyList() },
                    )
                }
            }
        }
        val foundIds = remember(found) { found.mapTo(HashSet()) { it.artworkId } }
        val list: @Composable (Modifier) -> Unit = {
            if (shown != null) {
                ArtworkCard(shown, distance(shown), photos.canTakePhotos, onCamera, it)
            } else {
                val onOpen = { artwork: ArtworkDto -> openCard(artwork.toCard()) }
                NearbyList(state, foundIds, photos, onPermission, onRefresh, onLastPhoto, onOpen, it)
            }
        }
        val screen = Modifier.fillMaxSize().padding(insets)
        if (isLandscape()) {
            Row(screen) {
                map(Modifier.weight(1f))
                list(Modifier.weight(1f))
            }
        } else {
            Column(screen) {
                map(Modifier.weight(if (shown == null) 2f else 1f))
                list(Modifier.weight(if (shown == null) 1f else 2f))
            }
        }
    }
}

/** Over the map, for the artworks almost in the same place: the user chooses one. */
@Composable
private fun BoxScope.TouchedArtworks(
    artworks: List<MapArtwork>,
    distance: (MapArtwork) -> Double?,
    maxHeight: Dp,
    onOpen: (MapArtwork) -> Unit,
    onClose: () -> Unit,
) = Surface(
    Modifier.align(Alignment.TopCenter).padding(8.dp).fillMaxWidth(),
    shape = MaterialTheme.shapes.medium,
    shadowElevation = 4.dp,
) {
    Row {
        Column(Modifier.weight(1f).heightIn(max = maxHeight).verticalScroll(rememberScrollState()).padding(start = 12.dp)) {
            artworks.forEachIndexed { index, artwork ->
                if (index > 0) HorizontalDivider()
                ArtworkRow(artwork.card.name, artwork.found, artworkState(artwork.found, distance(artwork)), onOpen = { onOpen(artwork) })
            }
        }
        IconButton(onClose) { Icon(painterResource(R.drawable.close), stringResource(R.string.close)) }
    }
}
