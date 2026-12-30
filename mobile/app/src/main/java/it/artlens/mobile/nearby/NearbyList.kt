package it.artlens.mobile.nearby

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import it.artlens.mobile.ActionButton
import it.artlens.mobile.R
import it.artlens.mobile.location.CompassStatus
import it.artlens.mobile.photo.PhotoUiState
import java.util.Locale
import kotlin.math.roundToInt

/** Known artworks around the user, the ones in front of the camera first. */
@Composable
fun NearbyList(
    state: NearbyState,
    photos: PhotoUiState,
    onPermission: () -> Unit,
    onRefresh: () -> Unit,
    onLastPhoto: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
        item {
            Row(Modifier.padding(bottom = 6.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (photos.broken) Text(stringResource(R.string.app_not_complete), color = MaterialTheme.colorScheme.error)
                    Text(stringResource(R.string.nearby_title), style = MaterialTheme.typography.titleMedium)
                    Notice(state, enabled = state.canChangeCatalog(photos.analyzing), onPermission, onRefresh)
                }
                if (photos.analyzing || photos.results.isNotEmpty()) {
                    TextButton(onLastPhoto) { Text(stringResource(R.string.photo_last)) }
                }
            }
        }
        items(state.artworks.orEmpty(), key = { it.card.artworkId }) { ArtworkRow(it, Modifier.animateItem()) }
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

@Composable
private fun ArtworkRow(artwork: NearbyArtwork, modifier: Modifier) = Column(modifier.fillMaxWidth()) {
    HorizontalDivider()
    // With a large text the place goes under the name.
    FlowRow(Modifier.fillMaxWidth().padding(vertical = 10.dp), Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
        Text(artwork.card.name, Modifier.padding(end = 12.dp), style = MaterialTheme.typography.bodyLarge)
        Text(whereText(artwork), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    }
}

/** Such as "in front, 107 m". Without a direction only the distance is left. */
@Composable
private fun whereText(artwork: NearbyArtwork): String {
    if (artwork.bearingDeg == null) return stringResource(R.string.nearby_here)
    val distance = distanceText(artwork.distanceM, LocalConfiguration.current.locales[0])
    return artwork.side?.let { "${stringResource(it.label())}, $distance" } ?: distance
}

internal fun distanceText(meters: Double, locale: Locale): String =
    if (meters < 999.5) "${meters.roundToInt()} m" else "%.1f km".format(locale, meters / 1000)

@StringRes
private fun Side.label(): Int = when (this) {
    Side.FRONT -> R.string.side_front
    Side.RIGHT -> R.string.side_right
    Side.BEHIND -> R.string.side_behind
    Side.LEFT -> R.string.side_left
}
