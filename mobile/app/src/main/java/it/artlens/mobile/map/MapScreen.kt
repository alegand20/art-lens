package it.artlens.mobile.map

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import it.artlens.mobile.R
import it.artlens.mobile.ScreenTitle
import it.artlens.mobile.isLandscape
import it.artlens.mobile.nearby.NearbyList
import it.artlens.mobile.nearby.NearbyState
import it.artlens.mobile.photo.PhotoUiState

/** The first screen: the map, and under it the known artworks around the user. */
@Composable
fun MapScreen(
    state: NearbyState,
    photos: PhotoUiState,
    onPermission: () -> Unit,
    onRefresh: () -> Unit,
    onLastPhoto: () -> Unit,
    onProfile: () -> Unit,
) = Scaffold(
    topBar = {
        ScreenTitle(stringResource(R.string.app_name)) {
            IconButton(onProfile) { Icon(painterResource(R.drawable.person), stringResource(R.string.profile_title)) }
        }
    },
) { insets ->
    val map: @Composable (Modifier) -> Unit = { StreetMap(state.area?.center, state.heading, it) }
    val list: @Composable (Modifier) -> Unit = { NearbyList(state, photos, onPermission, onRefresh, onLastPhoto, it) }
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
