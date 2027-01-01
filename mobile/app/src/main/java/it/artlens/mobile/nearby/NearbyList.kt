package it.artlens.mobile.nearby

import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import it.artlens.mobile.ActionButton
import it.artlens.mobile.R
import it.artlens.mobile.catalog.ArtworkDto
import it.artlens.mobile.location.CompassStatus
import it.artlens.mobile.map.NumberedSign
import it.artlens.mobile.map.numberSize
import it.artlens.mobile.photo.PhotoUiState
import java.util.Locale
import kotlin.math.roundToInt

/** Known artworks around the user, the ones in front of the camera first. */
@Composable
fun NearbyList(
    state: NearbyState,
    foundIds: Set<String>,
    photos: PhotoUiState,
    onPermission: () -> Unit,
    onRefresh: () -> Unit,
    onLastPhoto: () -> Unit,
    onOpen: (ArtworkDto) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
        item {
            Column(Modifier.padding(bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (photos.broken) Text(stringResource(R.string.app_not_complete), color = MaterialTheme.colorScheme.error)
                FlowRow(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.nearby_title), Modifier.padding(end = 10.dp), style = MaterialTheme.typography.titleMedium)
                    if (photos.analyzing || photos.results.isNotEmpty()) {
                        TextButton(onLastPhoto) { Text(stringResource(R.string.photo_last)) }
                    }
                    Legend()
                }
                Notice(state, enabled = state.canChangeCatalog(photos.analyzing), onPermission, onRefresh)
            }
        }
        items(state.artworks.orEmpty(), key = { it.card.artworkId }) {
            Column(Modifier.animateItem()) {
                HorizontalDivider()
                ArtworkRow(it.card.name, found = it.card.artworkId in foundIds, whereText(it), onOpen = { onOpen(it.card) })
            }
        }
        state.mapCards?.takeIf { it.totalInRadius > it.cards.size }?.let {
            item {
                HorizontalDivider()
                Text(
                    stringResource(R.string.map_only_closest, it.cards.size, it.totalInRadius),
                    Modifier.padding(vertical = 10.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun Notice(state: NearbyState, enabled: Boolean, onPermission: () -> Unit, onRefresh: () -> Unit) {
    when (state.notice) {
        NearbyNotice.NO_POSITION -> PositionNotice(state.position, onPermission)
        NearbyNotice.LOADING -> Text(stringResource(R.string.nearby_loading))
        NearbyNotice.NOTHING_HERE -> Text(stringResource(R.string.nearby_nothing))
        NearbyNotice.NOT_DOWNLOADED -> {
            Text(stringResource(R.string.nearby_not_downloaded))
            ActionButton(stringResource(R.string.retry), onRefresh, enabled = enabled)
        }
        NearbyNotice.SAVED_LIST -> {
            Text(stringResource(R.string.nearby_saved_list), style = MaterialTheme.typography.bodySmall)
            DirectionHint(state.compass)
        }
        null -> DirectionHint(state.compass)
    }
}

/** Always one line, also with a large text, so that the list does not move when the user raises the phone. */
@Composable
private fun DirectionHint(status: CompassStatus) {
    val text = when (status) {
        CompassStatus.Missing -> R.string.nearby_order_distance
        CompassStatus.Waiting, CompassStatus.NotHorizontal -> R.string.nearby_raise_phone
        CompassStatus.Unreliable -> R.string.nearby_draw_eight
        is CompassStatus.Ready -> R.string.nearby_order_direction
    }
    val style = MaterialTheme.typography.bodySmall
    Text(
        stringResource(text),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        softWrap = false,
        style = style,
        autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = style.fontSize, stepSize = 0.5.sp),
    )
}

/** Also for the places touched on the map. @param number of a stop, null when there is no order. */
@Composable
fun ArtworkRow(name: String, found: Boolean, details: String, onOpen: () -> Unit, number: Int? = null) {
    val open = Modifier.clickable(onClickLabel = stringResource(R.string.history_details), role = Role.Button, onClick = onOpen)
    Row(open.heightIn(min = 48.dp).padding(vertical = 10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        PlaceSign(found, number)
        // With a large text the details go under the name.
        FlowRow(Modifier.weight(1f), Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
            Text(name, Modifier.padding(end = 12.dp), style = MaterialTheme.typography.bodyLarge)
            Text(details, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** The same sign that is on the map. Among numbers it is as large as they are, so that a name does not move when it changes. */
@Composable
fun PlaceSign(found: Boolean, number: Int?) =
    if (number != null && !found) NumberedSign(number) else ArtworkSign(found, Modifier.size(if (number == null) 18.dp else numberSize()))

@Composable
private fun ArtworkSign(found: Boolean, modifier: Modifier) = Image(
    painterResource(if (found) R.drawable.artwork_found else R.drawable.artwork_to_find),
    stringResource(if (found) R.string.artwork_found else R.string.artwork_to_find),
    modifier,
)

@Composable
private fun Legend() = Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
    for (found in listOf(true, false)) {
        // The text next to it says the same.
        ArtworkSign(found, Modifier.size(14.dp).clearAndSetSemantics { })
        Text(
            stringResource(if (found) R.string.artwork_found else R.string.artwork_to_find),
            Modifier.padding(end = if (found) 4.dp else 0.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelSmall,
        )
    }
}

/** Such as "in front, 107 m". Without a direction only the distance is left. */
@Composable
private fun whereText(artwork: NearbyArtwork): String =
    listOfNotNull(artwork.side?.let { stringResource(it.label()) }, distanceOrHere(artwork.distanceM)).joinToString()

@Composable
fun distanceOrHere(meters: Double): String =
    if (meters < ON_THE_SPOT_M) stringResource(R.string.nearby_here) else distanceText(meters, LocalConfiguration.current.locales[0])

internal fun distanceText(meters: Double, locale: Locale): String =
    if (meters < 999.5) "${meters.roundToInt()} m" else "%.1f km".format(locale, meters / 1000)

@StringRes
private fun Side.label(): Int = when (this) {
    Side.FRONT -> R.string.side_front
    Side.RIGHT -> R.string.side_right
    Side.BEHIND -> R.string.side_behind
    Side.LEFT -> R.string.side_left
}
