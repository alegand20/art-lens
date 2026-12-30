package it.artlens.mobile.itinerary

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import it.artlens.mobile.ActionButton
import it.artlens.mobile.R
import it.artlens.mobile.ScreenTitle
import it.artlens.mobile.Thumbnail
import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.location.distanceM
import it.artlens.mobile.nearby.distanceText
import it.artlens.mobile.network.ApiException

/**
 * The itineraries that the user can choose, in the order of the server: from the closest one.
 *
 * @param user position, null when it is not known.
 */
@Composable
fun ItinerariesScreen(state: ItinerariesState, user: PointDto?, onRefresh: () -> Unit, onOpen: (ItinerarySummaryDto) -> Unit) {
    // Again when the position arrives, because it changes the order.
    LaunchedEffect(user == null) { onRefresh() }
    Scaffold(
        topBar = {
            Column {
                ScreenTitle(stringResource(R.string.itineraries_title))
                LoadingBar(state.loading)
            }
        },
    ) { insets ->
        LazyColumn(
            Modifier.fillMaxSize().padding(insets),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val offer = state.offer
            // Always there, also when it is empty: a new item above the first one would stay out of sight.
            item(key = "message") {
                when {
                    state.problem != null -> {
                        val text = if (offer == null) problemLabel(state.problem, R.string.itineraries_failed) else R.string.nearby_saved_list
                        Problem(text, onRetry = onRefresh.takeIf { !state.loading })
                    }
                    offer == null -> Text(stringResource(R.string.itineraries_loading))
                    offer.itineraries.isEmpty() -> Text(stringResource(R.string.itineraries_none))
                }
            }
            items(offer?.itineraries.orEmpty(), key = { it.itineraryId }) {
                ItineraryCard(it, user, state.refreshes, onOpen = { onOpen(it) })
            }
        }
    }
}

/** Author and license of the image are with its artwork, inside the itinerary. */
@Composable
private fun ItineraryCard(itinerary: ItinerarySummaryDto, user: PointDto?, refreshes: Int, onOpen: () -> Unit) = OutlinedCard(Modifier.fillMaxWidth()) {
    Row(
        Modifier.fillMaxWidth()
            .clickable(onClickLabel = stringResource(R.string.history_details), role = Role.Button, onClick = onOpen)
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Thumbnail(itinerary.image, refreshes)
        Column {
            val grey = MaterialTheme.colorScheme.onSurfaceVariant
            Text(itineraryName(itinerary.title, itinerary.areaName), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.itinerary_stops, itinerary.stopCount), color = grey, style = MaterialTheme.typography.bodyMedium)
            if (user != null) {
                val distance = distanceText(distanceM(user, itinerary.center), LocalConfiguration.current.locales[0])
                Text(stringResource(R.string.itinerary_distance, distance), color = grey, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** Such as "Chiese romaniche · Roma". */
internal fun itineraryName(title: String, areaName: String): String = "$title · $areaName"

/** The place is always there, so that the list does not move. */
@Composable
internal fun LoadingBar(loading: Boolean) = Box(Modifier.fillMaxWidth().height(4.dp)) {
    if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
}

/** @param onRetry null while there is nothing to touch. */
@Composable
internal fun Problem(@StringRes text: Int, onRetry: (() -> Unit)?) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(stringResource(text), color = MaterialTheme.colorScheme.error)
    ActionButton(stringResource(R.string.retry), onClick = { onRetry?.invoke() }, enabled = onRetry != null)
}

/** @param other when there is nothing special to say. */
@StringRes
internal fun problemLabel(problem: ApiException, @StringRes other: Int): Int = when (problem) {
    is ApiException.Unauthorized -> R.string.itineraries_refused
    is ApiException.NotFound -> R.string.itinerary_gone
    else -> other
}
