package it.artlens.mobile.testscreen

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import it.artlens.mobile.camera.CameraScreen
import it.artlens.mobile.recognition.LocalDecision

/** Temporary screen to try the recognition on photos of the camera or of the gallery. It will not be part of the final app. */
@Composable
fun RecognitionTestScreen(viewModel: RecognitionTestViewModel = viewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(PickMultipleVisualMedia(), viewModel::analyzeGallery)
    var cameraOpen by rememberSaveable { mutableStateOf(false) }
    // Also while the camera is open: the position must be ready at the shot.
    LifecycleStartEffect(viewModel) {
        viewModel.startFollowing()
        onStopOrDispose { viewModel.stopFollowing() }
    }

    if (cameraOpen) {
        CameraScreen(
            onPhoto = { photo, mode ->
                cameraOpen = false
                viewModel.analyzeShot(photo, mode)
            },
            onClose = { cameraOpen = false },
        )
        return
    }

    // With a large text the results are below the screen.
    val list = rememberLazyListState()
    LaunchedEffect(state.results.firstOrNull()) {
        if (state.results.isNotEmpty()) list.animateScrollToItem(FIRST_RESULT)
    }

    Scaffold(
        bottomBar = {
            PhotoButtons(
                enabled = !state.busy,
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
                Header(
                    state,
                    onTestPlace = viewModel::useTestPlace,
                    onPermission = viewModel::startFollowing,
                    onRefresh = viewModel::refreshCatalog,
                )
            }
            items(state.results, key = { it.number }) { ResultCard(it) }
        }
    }
}

@Composable
private fun Header(
    state: RecognitionTestUiState,
    onTestPlace: (TestPlace?) -> Unit,
    onPermission: () -> Unit,
    onRefresh: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Prova del riconoscimento", style = MaterialTheme.typography.headlineSmall)
        PositionPanel(state, onTestPlace, onPermission)
        CatalogText(state)
        state.error?.let { Text("Errore: $it", color = MaterialTheme.colorScheme.error) }
        OutlinedButton(onClick = onRefresh, enabled = !state.busy) {
            Text(if (state.downloading) "Scarico…" else "Aggiorna catalogo")
        }
        if (state.analyzing) Text("Analisi in corso…")
    }
}

/** Always visible, whatever the size of the text. The second button goes below when they do not fit in a row. */
@Composable
private fun PhotoButtons(enabled: Boolean, onShoot: () -> Unit, onPick: () -> Unit) {
    Surface(shadowElevation = 8.dp) {
        FlowRow(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Button(onClick = onShoot, enabled = enabled) { Text("Scatta una foto") }
            Button(onClick = onPick, enabled = enabled) { Text("Scegli le foto") }
        }
    }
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
            state.nearby?.takeIf { it.size in 1..5 }?.let { Text(it.joinToString(), style = MaterialTheme.typography.bodySmall) }
            Text(
                "Nodo ${catalog.nodeId}, versione ${catalog.catalogVersion}, scaricato ${catalog.downloadedAt}",
                style = MaterialTheme.typography.bodySmall,
            )
            if (!catalog.isComparable) {
                Text("I vettori sono di un altro modello: ogni foto va mandata all'edge.")
            }
        }
    }
}

@Composable
private fun ResultCard(result: PhotoResult) {
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            result.thumbnail?.let {
                Image(it.asImageBitmap(), contentDescription = "Foto ${result.number}", Modifier.size(96.dp))
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                when {
                    result.report != null -> ReportText(result.number, result.report)
                    result.direct != null -> Text(
                        "Foto ${result.number}: da mandare all'edge (${result.direct.text()})",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    else -> Text("Foto ${result.number}: errore. ${result.error}")
                }
                if (result.simulatedPosition) Text("Posizione finta", color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun ReportText(number: Int, report: PhotoReport) {
    Text("Foto $number: ${report.outcomeText()}", style = MaterialTheme.typography.titleSmall)
    report.ranking.take(2).forEachIndexed { index, artwork ->
        Text("${index + 1}. ${artwork.name}: somiglianza ${"%.2f".format(artwork.similarity)}")
    }
    Text(
        "${report.totalTime.inWholeMilliseconds} ms in totale, di cui ${report.embedTime.inWholeMilliseconds} per il modello",
        style = MaterialTheme.typography.bodySmall,
    )
}

private fun DirectToEdge.text(): String = when (this) {
    DirectToEdge.PICTURE -> "foto di un'immagine"
    DirectToEdge.GALLERY -> "foto della galleria"
    DirectToEdge.NO_POSITION -> "posizione non disponibile"
    DirectToEdge.NOTHING_NEARBY -> "nessuna opera del catalogo vicina a te"
    DirectToEdge.OTHER_MODEL -> "vettori di un altro modello"
}

private fun PhotoReport.outcomeText(): String = when (val outcome = decision) {
    is LocalDecision.Recognized -> "riconosciuta, ${ranking.first().name}"
    is LocalDecision.AskEdge -> when (outcome.reason) {
        LocalDecision.Reason.NO_CANDIDATES -> "da mandare all'edge (nessun candidato)"
        LocalDecision.Reason.WEAK_MATCH -> "da mandare all'edge (somiglianza debole)"
        LocalDecision.Reason.AMBIGUOUS -> "da mandare all'edge (due opere simili)"
    }
}

/** Position in the list: the header comes first. */
private const val FIRST_RESULT = 1
