package it.artlens.mobile.map

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import it.artlens.mobile.R
import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.location.Heading
import it.artlens.mobile.nearby.ArtworkRow

/**
 * The map, or the radar in its place when it cannot be loaded. A finger can cover more places: then the user chooses one.
 *
 * @param onRadar the ones that the radar shows.
 * @param shown the one that the user is looking at, null when there is none.
 * @param overview true to start from a view of all the places, instead of the user.
 * @param details what is written next to a name, when the user must choose.
 */
@Composable
fun PlacesMap(
    user: PointDto?,
    heading: Heading?,
    places: List<MapPlace>,
    onRadar: List<MapPlace>,
    shown: MapPlace?,
    details: @Composable (MapPlace) -> String,
    onOpen: (id: String) -> Unit,
    modifier: Modifier = Modifier,
    overview: Boolean = false,
) = BoxWithConstraints(modifier) {
    // Whatever opens a place also closes the choice.
    var touchedIds by rememberSaveable(shown?.id) { mutableStateOf(emptyList<String>()) }
    val touched = touchedIds.mapNotNull { id -> places.find { it.id == id } }
    BackHandler(enabled = touched.isNotEmpty()) { touchedIds = emptyList() }
    val open = { id: String ->
        touchedIds = emptyList()
        onOpen(id)
    }
    val onTouch = { ids: List<String> ->
        val only = ids.singleOrNull()
        if (only != null) open(only) else touchedIds = ids
    }
    val radar: (@Composable (Modifier) -> Unit)? = user?.let { center ->
        { modifier -> Radar(center, heading, onRadar, shown, onTouch, modifier) }
    }
    StreetMap(user, heading, places, shown, overview, onTouch, radar, Modifier.fillMaxSize())
    if (touched.isNotEmpty()) {
        // All of it when it is small, because of the card below.
        val height = if (shown == null) maxHeight / 2 else maxHeight - 16.dp
        TouchedPlaces(touched, details, height, open, onClose = { touchedIds = emptyList() })
    }
}

/** Over the map, for the places almost in the same point. */
@Composable
private fun BoxScope.TouchedPlaces(
    places: List<MapPlace>,
    details: @Composable (MapPlace) -> String,
    maxHeight: Dp,
    onOpen: (id: String) -> Unit,
    onClose: () -> Unit,
) = Surface(
    Modifier.align(Alignment.TopCenter).padding(8.dp).fillMaxWidth(),
    shape = MaterialTheme.shapes.medium,
    shadowElevation = 4.dp,
) {
    Row {
        Column(Modifier.weight(1f).heightIn(max = maxHeight).verticalScroll(rememberScrollState()).padding(start = 12.dp)) {
            places.forEachIndexed { index, place ->
                if (index > 0) HorizontalDivider()
                ArtworkRow(place.name, place.found, details(place), onOpen = { onOpen(place.id) }, number = place.number)
            }
        }
        IconButton(onClose) { Icon(painterResource(R.drawable.close), stringResource(R.string.close)) }
    }
}
