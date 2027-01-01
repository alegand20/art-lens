package it.artlens.mobile.map

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import it.artlens.mobile.ActionButton
import it.artlens.mobile.ArtworkImage
import it.artlens.mobile.ArtworkText
import it.artlens.mobile.R
import it.artlens.mobile.catalog.ArtworkCardDto
import it.artlens.mobile.history.typeLabel
import it.artlens.mobile.nearby.PlaceSign
import it.artlens.mobile.nearby.distanceOrHere

/**
 * What is known about an artwork of the map. It confirms nothing: opening it, or taking a photo from here, does not change
 * how the photo is recognized.
 *
 * @param distanceM null when the position of the user is not known.
 */
@Composable
fun ArtworkCard(artwork: MapArtwork, distanceM: Double?, canTakePhotos: Boolean, onCamera: () -> Unit, modifier: Modifier = Modifier) =
    PlaceCard(artwork.place, artworkState(artwork.found, distanceM), canTakePhotos, onCamera, modifier) { ArtworkDetails(artwork.card) }

/**
 * Card of something that is on the map, under the map itself.
 *
 * @param state written next to its sign.
 * @param photo words of the button that opens the camera.
 */
@Composable
fun PlaceCard(
    place: MapPlace,
    state: String,
    canTakePhotos: Boolean,
    onCamera: () -> Unit,
    modifier: Modifier = Modifier,
    @StringRes photo: Int = R.string.artwork_photograph,
    content: @Composable () -> Unit,
) = Column(modifier) {
    // Another place starts from the top.
    key(place.id) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(place.name, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                PlaceSign(place.found, place.number)
                Text(state)
            }
            content()
        }
    }
    Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
        val context = LocalContext.current
        ActionButton(stringResource(photo), onCamera, Modifier.weight(1f), main = true, enabled = canTakePhotos)
        ActionButton(
            stringResource(R.string.artwork_directions),
            onClick = { context.openDirections(place.location, place.name) },
            Modifier.weight(1f),
        )
    }
}

/** Image with its author and license, type, description and sources. */
@Composable
fun ArtworkDetails(card: ArtworkCardDto) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    card.image?.let { ArtworkImage(it, refreshes = 0) }
    Text(stringResource(typeLabel(card.type)), color = MaterialTheme.colorScheme.onSurfaceVariant)
    ArtworkText(card)
}

/** Such as "found, 107 m". */
@Composable
fun artworkState(found: Boolean, distanceM: Double?): String =
    listOfNotNull(stringResource(if (found) R.string.artwork_found else R.string.artwork_to_find), distanceM?.let { distanceOrHere(it) })
        .joinToString()
