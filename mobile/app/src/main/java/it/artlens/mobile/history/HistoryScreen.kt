package it.artlens.mobile.history

import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import it.artlens.mobile.CompactText
import it.artlens.mobile.R
import it.artlens.mobile.ScreenTitle
import it.artlens.mobile.catalog.ArtworkCardDto
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Artworks found by the user, day by day from the most recent. */
@Composable
fun HistoryScreen(onShowOnMap: (ArtworkCardDto) -> Unit, viewModel: HistoryViewModel = viewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var removingId by rememberSaveable { mutableStateOf<String?>(null) }
    var removingAll by rememberSaveable { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf(HistoryFilter.ALL) }
    LaunchedEffect(viewModel) { viewModel.refresh() }
    Scaffold(
        topBar = {
            Column {
                TopBar(
                    canRefresh = !state.refreshing,
                    onRefresh = viewModel::refresh,
                    canRemove = !state.items.isNullOrEmpty(),
                    onRemoveAll = { removingAll = true },
                )
                Filters(filter, onChoose = { filter = it })
                // The place is always there, so that the list does not move.
                Box(Modifier.fillMaxWidth().height(4.dp)) { if (state.refreshing) LinearProgressIndicator(Modifier.fillMaxWidth()) }
            }
        },
    ) { insets ->
        val days = state.items.orEmpty().filter { filter.accepts(it.entry) }.byDay(ZoneId.systemDefault())
        // Every filter starts from its first entry.
        val list = rememberSaveable(filter, saver = LazyListState.Saver) { LazyListState() }
        LazyColumn(
            Modifier.fillMaxSize().padding(insets),
            list,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Always there, also without messages: a new item above the first one would stay out of sight.
            item(key = "messages") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!state.upToDate) Text(stringResource(R.string.history_not_updated), color = MaterialTheme.colorScheme.error)
                    if (days.isEmpty() && state.items != null && !state.refreshing) Text(stringResource(filter.empty))
                }
            }
            days.forEach { (day, entries) ->
                item(key = day.toString()) { Day(day) }
                items(entries, key = { it.requestId }) { item ->
                    HistoryCard(
                        item,
                        state.refreshes,
                        onShowOnMap = { onShowOnMap(item.entry.artwork) },
                        onRemove = { removingId = item.requestId },
                    )
                }
            }
        }
    }
    // Nothing to ask if meanwhile the entry was removed from another phone.
    state.items?.find { it.requestId == removingId }?.let { item ->
        RemoveDialog(
            question = stringResource(R.string.history_remove_question),
            explanation = stringResource(R.string.history_remove_explanation, item.entry.artwork.name),
            action = stringResource(R.string.history_remove),
            onConfirm = {
                viewModel.remove(item.requestId)
                removingId = null
            },
            onCancel = { removingId = null },
        )
    }
    if (removingAll) {
        RemoveDialog(
            question = stringResource(R.string.history_remove_all_question),
            explanation = stringResource(R.string.history_remove_all_explanation, state.items.orEmpty().size),
            action = stringResource(R.string.history_remove_all_confirm),
            onConfirm = {
                viewModel.removeAll()
                removingAll = false
            },
            onCancel = { removingAll = false },
        )
    }
}

/** It stays in its place while the list scrolls. */
@Composable
private fun TopBar(canRefresh: Boolean, onRefresh: () -> Unit, canRemove: Boolean, onRemoveAll: () -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    ScreenTitle(stringResource(R.string.history_title)) {
        Box {
            IconButton({ open = true }) { Icon(painterResource(R.drawable.more), stringResource(R.string.more_actions)) }
            DropdownMenu(open, onDismissRequest = { open = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.history_refresh)) },
                    onClick = {
                        open = false
                        onRefresh()
                    },
                    enabled = canRefresh,
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.history_remove_all)) },
                    onClick = {
                        open = false
                        onRemoveAll()
                    },
                    enabled = canRemove,
                )
            }
        }
    }
}

/** The three filters fit in a narrow phone also with a large text. If they do not, the row scrolls. */
@Composable
private fun Filters(chosen: HistoryFilter, onChoose: (HistoryFilter) -> Unit) = CompactText {
    Row(
        Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        HistoryFilter.entries.forEach {
            FilterChip(it == chosen, { onChoose(it) }, label = { Text(stringResource(it.label)) })
        }
    }
}

@Composable
private fun Day(day: LocalDate) {
    val today = LocalDate.now()
    val text = when (day) {
        today -> stringResource(R.string.history_today)
        today.minusDays(1) -> stringResource(R.string.history_yesterday)
        else -> DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(LocalConfiguration.current.locales[0]).format(day)
    }
    Text(
        text,
        Modifier.padding(top = 4.dp).semantics { heading() },
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.titleSmall,
    )
}

@Composable
private fun RemoveDialog(question: String, explanation: String, action: String, onConfirm: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(question) },
        text = { Text(explanation) },
        confirmButton = { TextButton(onConfirm) { Text(action) } },
        dismissButton = { TextButton(onCancel) { Text(stringResource(R.string.cancel)) } },
    )
}
