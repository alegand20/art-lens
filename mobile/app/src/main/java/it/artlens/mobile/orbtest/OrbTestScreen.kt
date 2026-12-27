package it.artlens.mobile.orbtest

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import it.artlens.mobile.orb.LocalDecision

/** Temporary screen of the ORB test. It will not be part of the final app. */
@Composable
fun OrbTestScreen(viewModel: OrbTestViewModel = viewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(PickMultipleVisualMedia(), viewModel::analyze)

    Scaffold { insets ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(insets),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Header(state) { picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }
            }
            items(state.results, key = { it.number }) { ResultCard(it) }
        }
    }
}

@Composable
private fun Header(state: OrbTestUiState, onPick: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Prova di ORB", style = MaterialTheme.typography.headlineSmall)
        Text(
            when {
                state.loading -> "Preparo le immagini di riferimento…"
                state.error != null -> "Errore: ${state.error}"
                state.catalog.isEmpty() ->
                    "Mancano le foto di riferimento: esegui tools/download_references.py e reinstalla l'app."
                else -> "${state.catalog.size} opere, ${state.catalog.sumOf { it.references.size }} foto di riferimento"
            },
        )
        Button(onClick = onPick, enabled = state.catalog.isNotEmpty() && !state.analyzing) {
            Text(if (state.analyzing) "Analisi in corso…" else "Scegli le foto")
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
                val report = result.report
                if (report == null) {
                    Text("Foto ${result.number}: errore. ${result.error}")
                } else {
                    ReportText(result.number, report)
                }
            }
        }
    }
}

@Composable
private fun ReportText(number: Int, report: OrbReport) {
    Text("Foto $number", style = MaterialTheme.typography.titleMedium)
    report.variants.forEach { run ->
        Text("${run.variant.label}: ${run.outcomeText()}", style = MaterialTheme.typography.titleSmall)
        run.ranking.take(2).forEachIndexed { index, artwork ->
            Text("${index + 1}. ${artwork.name}: ${artwork.inliers} punti concordi su ${artwork.goodMatches}")
        }
        val total = report.prepareTime + run.extractTime + run.matchTime
        Text(
            "${total.inWholeMilliseconds} ms in totale, ${report.comparisons} confronti",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

private fun VariantReport.outcomeText(): String = when (val outcome = decision) {
    is LocalDecision.Recognized -> "riconosciuta, ${ranking.first().name}"
    is LocalDecision.AskEdge -> when (outcome.reason) {
        LocalDecision.Reason.NO_CANDIDATES -> "da mandare all'edge (nessun candidato)"
        LocalDecision.Reason.WEAK_MATCH -> "da mandare all'edge (somiglianza debole)"
        LocalDecision.Reason.AMBIGUOUS -> "da mandare all'edge (due opere simili)"
    }
}
