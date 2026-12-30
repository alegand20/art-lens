package it.artlens.mobile.map

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import it.artlens.mobile.R
import it.artlens.mobile.ScreenTitle
import it.artlens.mobile.catalog.ArtworkCardDto
import it.artlens.mobile.catalog.ArtworkDto
import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.history.HistoryViewModel
import it.artlens.mobile.isLandscape
import it.artlens.mobile.location.distanceM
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
    val distance = { place: PointDto -> user?.let { distanceM(it, place) } }
    val openCard = { id: String -> artworks.find { it.card.artworkId == id }?.let { onArtwork(it.card) } ?: Unit }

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
            PlacesMap(
                user,
                state.heading,
                artworks.map { artwork -> artwork.place },
                onRadar.map { artwork -> artwork.place },
                shown?.place,
                details = { place -> artworkState(place.found, distance(place.location)) },
                openCard,
                it,
            )
        }
        val foundIds = remember(found) { found.mapTo(HashSet()) { it.artworkId } }
        val list: @Composable (Modifier) -> Unit = {
            if (shown != null) {
                ArtworkCard(shown, distance(shown.location), photos.canTakePhotos, onCamera, it)
            } else {
                val onOpen = { artwork: ArtworkDto -> onArtwork(artwork.toCard()) }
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
