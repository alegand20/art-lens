package it.artlens.mobile.testscreen

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import it.artlens.mobile.ActionButton
import it.artlens.mobile.BuildConfig
import it.artlens.mobile.R
import it.artlens.mobile.camera.CameraScreen
import it.artlens.mobile.history.HistoryScreen
import it.artlens.mobile.nodes.isMockCloud
import okhttp3.HttpUrl.Companion.toHttpUrl

/** Temporary screen to try the recognition on photos of the camera or of the gallery. It will not be part of the final app. */
@Composable
fun RecognitionTestScreen(viewModel: RecognitionTestViewModel = viewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val user by viewModel.user.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(PickMultipleVisualMedia(), viewModel::analyzeGallery)
    var cameraOpen by rememberSaveable { mutableStateOf(false) }
    var historyOpen by rememberSaveable { mutableStateOf(false) }
    // Also while the camera is open: the position must be ready at the shot.
    LifecycleStartEffect(viewModel) {
        viewModel.startFollowing()
        onStopOrDispose { viewModel.stopFollowing() }
    }

    if (cameraOpen) {
        CameraScreen(
            direction = viewModel::cameraDirection,
            onPhoto = { shot ->
                cameraOpen = false
                viewModel.analyzeShot(shot)
            },
            onClose = { cameraOpen = false },
        )
        return
    }

    if (historyOpen) {
        HistoryScreen(onClose = { historyOpen = false })
        return
    }

    // With a large text the results are below the screen.
    val list = rememberLazyListState()
    val hasResults = state.results.isNotEmpty()
    LaunchedEffect(hasResults, state.results.singleOrNull()?.search) {
        if (hasResults) list.animateScrollToItem(FIRST_RESULT)
    }

    val actions = remember(viewModel) {
        ResultActions(
            viewModel::cancelSearch,
            viewModel::retry,
            viewModel::refuseArtwork,
            viewModel::declarePicture,
            onRetake = { cameraOpen = true },
        )
    }

    Scaffold(
        bottomBar = {
            PhotoButtons(
                enabled = state.canTakePhotos,
                onShoot = { cameraOpen = true },
                onPick = { picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) },
            )
        },
    ) { insets ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(insets),
            state = list,
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                AccountRow(user?.email.orEmpty(), viewModel::signOut)
                Header(
                    state,
                    onTestPlace = viewModel::useTestPlace,
                    onPermission = viewModel::startFollowing,
                    onUseEdge = viewModel::useEdge,
                    onRemoveEdge = viewModel::removeEdge,
                    onRefresh = viewModel::refreshCatalog,
                    onHistory = { historyOpen = true },
                )
            }
            items(state.results, key = { it.number }) { ResultCard(it, actions) }
        }
    }
}

@Composable
private fun AccountRow(email: String, onSignOut: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(2f)) {
            Text(email, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (BuildConfig.SIMULATED_ACCOUNTS) Text("ACCOUNT SIMULATO", color = MaterialTheme.colorScheme.error)
        }
        ActionButton("Esci", onSignOut, Modifier.weight(1f))
    }
}

@Composable
private fun Header(
    state: RecognitionTestUiState,
    onTestPlace: (TestPlace?) -> Unit,
    onPermission: () -> Unit,
    onUseEdge: (String) -> Boolean,
    onRemoveEdge: () -> Unit,
    onRefresh: () -> Unit,
    onHistory: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Prova del riconoscimento", style = MaterialTheme.typography.headlineSmall)
        PositionPanel(state, onTestPlace, onPermission)
        NodeText(state)
        EdgePanel(state.manualEdge, enabled = state.canChangeCatalog, onUseEdge, onRemoveEdge)
        CatalogText(state)
        state.error?.let { Text("Errore: $it", color = MaterialTheme.colorScheme.error) }
        ActionButton(if (state.downloading) "Scarico…" else "Aggiorna catalogo", onRefresh, enabled = state.canChangeCatalog)
        ActionButton(stringResource(R.string.history_title), onHistory)
        if (state.analyzing) Text("Analisi in corso…")
    }
}

/** Always visible, whatever the size of the text. */
@Composable
private fun PhotoButtons(enabled: Boolean, onShoot: () -> Unit, onPick: () -> Unit) {
    Surface(shadowElevation = 8.dp) {
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ActionButton("Scatta foto", onShoot, Modifier.weight(1f), main = true, enabled = enabled)
            ActionButton("Scegli foto", onPick, Modifier.weight(1f), main = true, enabled = enabled)
        }
    }
}

@Composable
private fun NodeText(state: RecognitionTestUiState) {
    // Only a cloud on the computer, reached with "adb reverse", has this address.
    if (BuildConfig.CLOUD_URL.toHttpUrl().isMockCloud) {
        Text("CLOUD FINTO, solo per le prove", color = MaterialTheme.colorScheme.error)
    }
    val choice = state.nodes ?: return
    val fromCloud = choice.nodes.filter { it.url != state.manualEdge }
    if (!state.cloudAnswered) {
        Text("Il cloud non ha dato l'elenco degli edge" + if (fromCloud.isEmpty()) "." else ": uso l'ultimo salvato.")
    }
    val names = fromCloud.joinToString { it.nodeId }
    Text(
        when {
            fromCloud.isEmpty() -> "Nessun edge conosciuto dal cloud"
            choice.covering -> "Edge della zona: $names"
            else -> "Nessun edge copre questa zona, uso il più vicino: $names"
        },
    )
}

@Composable
private fun CatalogText(state: RecognitionTestUiState) {
    val catalog = state.catalog
    when {
        !state.ready -> if (state.error == null) Text("Preparo il modello…")
        catalog == null -> Text("Nessun catalogo salvato: tocca \"Aggiorna catalogo\".")
        else -> {
            if (catalog.nodeId.startsWith("mock")) {
                Text("EDGE FINTO, solo per le prove", color = MaterialTheme.colorScheme.error)
            }
            Text(
                "Opere salvate: ${catalog.cards.size}, immagini di riferimento: ${catalog.vectors.sumOf { it.vectors.size }}" +
                    state.nearby?.let { ". Vicine a te: ${it.size}" }.orEmpty(),
            )
            if (!catalog.isComplete) {
                Text("Ricevute ${catalog.cards.size} opere su ${catalog.totalInRadius}: il telefono non decide da solo.")
            }
            state.nearby?.takeIf { it.size in 1..5 }?.let { Text(it.joinToString(), style = MaterialTheme.typography.bodySmall) }
            Text(
                "Nodo ${catalog.nodeId}, versione ${catalog.catalogVersion}, scaricato ${catalog.downloadedAt}",
                style = MaterialTheme.typography.bodySmall,
            )
            if (!catalog.isComparable) {
                Text("I vettori sono di un altro modello: ogni foto va all'edge.")
            }
        }
    }
}

/** Position in the list: the header comes first. */
private const val FIRST_RESULT = 1
