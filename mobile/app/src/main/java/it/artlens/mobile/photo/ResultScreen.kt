package it.artlens.mobile.photo

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import it.artlens.mobile.R
import it.artlens.mobile.ScreenTitle

/** What was found for the last photo, or for the last ones chosen from the gallery. */
@Composable
fun ResultScreen(viewModel: PhotoViewModel, onRetake: () -> Unit, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val retake by rememberUpdatedState(onRetake)
    val actions = remember(viewModel) {
        ResultActions(
            viewModel::cancelSearch,
            viewModel::retry,
            viewModel::refuseArtwork,
            viewModel::declarePicture,
            onRetake = { retake() },
        )
    }
    Scaffold(topBar = { ScreenTitle(stringResource(R.string.result_title), onBack) }) { insets ->
        LazyColumn(
            Modifier.fillMaxSize().padding(insets),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(state.results, key = { it.number }) { ResultCard(it, showNumber = state.results.size > 1, actions) }
            if (state.analyzing) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.result_comparing), style = MaterialTheme.typography.titleMedium)
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                }
            } else if (state.results.isEmpty()) {
                // Android closed the app in the background: the photo was only in memory.
                item { Text(stringResource(R.string.result_none)) }
            }
        }
    }
}
