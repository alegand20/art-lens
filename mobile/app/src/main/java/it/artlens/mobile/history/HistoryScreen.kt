package it.artlens.mobile.history

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import it.artlens.mobile.ActionButton
import it.artlens.mobile.BuildConfig
import it.artlens.mobile.R
import okhttp3.HttpUrl.Companion.toHttpUrl

/** Artworks found by the user, from the most recent. */
@Composable
fun HistoryScreen(onClose: () -> Unit, viewModel: HistoryViewModel = viewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var removingId by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(viewModel) { viewModel.refresh() }
    BackHandler(onBack = onClose)
    Scaffold(
        // Always visible and close to the thumb, also with a long list.
        bottomBar = {
            Box(Modifier.navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)) {
                ActionButton(stringResource(R.string.back), onClose)
            }
        },
    ) { insets ->
        LazyColumn(
            Modifier.fillMaxSize().padding(insets),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { Header(state, viewModel::refresh) }
            items(state.items.orEmpty(), key = { it.requestId }) { item ->
                HistoryCard(item, state.refreshes, onRemove = { removingId = item.requestId })
            }
        }
    }
    // Nothing to ask if meanwhile the entry was removed from another phone.
    state.items?.find { it.requestId == removingId }?.let { item ->
        RemoveDialog(
            name = item.entry.artwork.name,
            onConfirm = {
                viewModel.remove(item.requestId)
                removingId = null
            },
            onCancel = { removingId = null },
        )
    }
}

@Composable
private fun Header(state: HistoryUiState, onRefresh: () -> Unit) {
    val red = MaterialTheme.colorScheme.error
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.history_title), style = MaterialTheme.typography.headlineSmall)
        if (BuildConfig.CLOUD_URL.toHttpUrl().host == "localhost") Text(stringResource(R.string.mock_cloud), color = red)
        if (!state.upToDate) Text(stringResource(R.string.history_not_updated), color = red)
        if (state.items?.isEmpty() == true && !state.refreshing) Text(stringResource(R.string.history_empty))
        ActionButton(
            stringResource(if (state.refreshing) R.string.history_refreshing else R.string.history_refresh),
            onRefresh,
            enabled = !state.refreshing,
        )
    }
}

@Composable
private fun RemoveDialog(name: String, onConfirm: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.history_remove_question)) },
        text = { Text(stringResource(R.string.history_remove_explanation, name)) },
        confirmButton = { TextButton(onConfirm) { Text(stringResource(R.string.history_remove)) } },
        dismissButton = { TextButton(onCancel) { Text(stringResource(R.string.cancel)) } },
    )
}
