package it.artlens.mobile.history

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import it.artlens.mobile.ActionButton
import it.artlens.mobile.BuildConfig
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Simple list, to try the saving and the exchange with the cloud. The final one will also have images and sources. */
@Composable
fun HistoryScreen(onClose: () -> Unit, viewModel: HistoryViewModel = viewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(viewModel) { viewModel.refresh() }
    BackHandler(onBack = onClose)
    Scaffold(
        // Always visible and close to the thumb, also with a long list.
        bottomBar = {
            Box(Modifier.navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)) { ActionButton("Indietro", onClose) }
        },
    ) { insets ->
        LazyColumn(
            Modifier.fillMaxSize().padding(insets),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { Header(state, viewModel::refresh) }
            items(state.items.orEmpty(), key = { it.requestId }) { Entry(it) }
        }
    }
}

@Composable
private fun Header(state: HistoryUiState, onRefresh: () -> Unit) {
    val red = MaterialTheme.colorScheme.error
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Cronologia", style = MaterialTheme.typography.headlineSmall)
        if (BuildConfig.CLOUD_URL.toHttpUrl().host == "localhost") Text("CLOUD FINTO, solo per le prove", color = red)
        if (!state.upToDate) Text("Non riesco ad aggiornarla dal cloud: vedi le voci salvate su questo telefono.", color = red)
        if (state.items?.isEmpty() == true && !state.refreshing) Text("Nessuna opera salvata")
        ActionButton(if (state.refreshing) "Aggiorno…" else "Aggiorna cronologia", onRefresh, enabled = !state.refreshing)
    }
}

@Composable
private fun Entry(item: HistoryItem) {
    val entry = item.entry
    val small = MaterialTheme.typography.bodySmall
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (item.mock) Text("Dati finti", color = MaterialTheme.colorScheme.error, style = small)
            if (item.simulatedPosition) Text("Posizione finta", color = MaterialTheme.colorScheme.error, style = small)
            val name = entry.artwork.name
            Text(if (entry.status == "recognized") name else "Forse è $name, non confermato", style = MaterialTheme.typography.titleMedium)
            Text("${TIME.format(item.recognizedAt.atZone(ZoneId.systemDefault()))}, trovata da: ${entry.resolvedBy}", style = small)
            if (entry.mode != "on_site") Text("Non è una visita", style = small)
            when (item.state) {
                HistoryState.TO_SEND -> Text("Da inviare al cloud", style = small)
                HistoryState.REFUSED -> Text("Solo su questo telefono: il cloud non l'ha accettata", style = small)
                HistoryState.SENT, HistoryState.TO_REMOVE -> Unit
            }
        }
    }
}

private val TIME = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
