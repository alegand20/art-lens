package it.artlens.mobile.testtools

import androidx.annotation.StringRes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import it.artlens.mobile.ActionButton
import it.artlens.mobile.BuildConfig
import it.artlens.mobile.R
import it.artlens.mobile.catalog.LocalCatalog
import it.artlens.mobile.nearby.NearbyState
import it.artlens.mobile.network.ApiException
import it.artlens.mobile.nodes.isMockCloud
import okhttp3.HttpUrl.Companion.toHttpUrl

/** Edges given by the cloud for this area. */
@Composable
fun NodeText(state: NearbyState) {
    // Only a cloud on the computer, reached with "adb reverse", has this address.
    if (BuildConfig.CLOUD_URL.toHttpUrl().isMockCloud) Text(stringResource(R.string.mock_cloud), color = MaterialTheme.colorScheme.error)
    val choice = state.nodes ?: return
    val names = choice.nodes.filter { it.url != state.manualEdge }.joinToString { it.nodeId }
    if (!state.cloudAnswered) {
        Text(stringResource(if (names.isEmpty()) R.string.nodes_no_list else R.string.nodes_saved_list))
    }
    Text(
        when {
            names.isEmpty() -> stringResource(R.string.nodes_none)
            choice.covering -> stringResource(R.string.nodes_covering, names)
            else -> stringResource(R.string.nodes_closest, names)
        },
    )
}

@Composable
fun CatalogPanel(state: NearbyState, enabled: Boolean, onRefresh: () -> Unit) {
    val catalog = state.catalog
    if (catalog != null) CatalogText(catalog, state.artworks?.size) else if (state.loaded) Text(stringResource(R.string.catalog_none))
    state.problem?.let { Text(stringResource(it.catalogText()), color = MaterialTheme.colorScheme.error) }
    ActionButton(stringResource(if (state.downloading) R.string.catalog_updating else R.string.catalog_update), onRefresh, enabled = enabled)
}

@Composable
private fun CatalogText(catalog: LocalCatalog, nearby: Int?) {
    if (catalog.isMock) Text(stringResource(R.string.mock_edge), color = MaterialTheme.colorScheme.error)
    Text(stringResource(R.string.catalog_size, catalog.cards.size, catalog.vectors.sumOf { it.vectors.size }))
    if (nearby != null) Text(stringResource(R.string.catalog_nearby, nearby))
    if (!catalog.isComplete) Text(stringResource(R.string.catalog_incomplete, catalog.cards.size, catalog.totalInRadius))
    if (!catalog.isComparable) Text(stringResource(R.string.catalog_other_model))
    Text(
        stringResource(R.string.catalog_origin, catalog.nodeId, catalog.catalogVersion, catalog.downloadedAt.toString()),
        style = MaterialTheme.typography.bodySmall,
    )
}

@StringRes
private fun ApiException.catalogText(): Int = when (this) {
    is ApiException.Unreachable -> R.string.catalog_unreachable
    is ApiException.TooSlow -> R.string.catalog_too_slow
    is ApiException.NoToken -> R.string.catalog_no_token
    is ApiException.Unauthorized -> R.string.catalog_unauthorized
    is ApiException.Unavailable -> R.string.catalog_unavailable
    is ApiException.NoNode -> R.string.catalog_no_node
    is ApiException.Refused -> R.string.catalog_refused
    is ApiException.CloudUnreachable, is ApiException.StillSearching, is ApiException.NotFound, is ApiException.InvalidAnswer ->
        R.string.catalog_invalid
}
