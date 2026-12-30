package it.artlens.mobile

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import it.artlens.mobile.catalog.ArtworkCardDto

/** Description and sources, which can be opened. */
@Composable
fun ArtworkText(card: ArtworkCardDto) = Column {
    card.description?.let { Text(it) }
    card.sources.forEach { WebLink(stringResource(R.string.result_source, it.title), it.url, MaterialTheme.typography.bodyLarge) }
}

/** It says when a photo was taken with an invented position, or received an invented answer. */
@Composable
fun InventedNote(mock: Boolean, simulatedPosition: Boolean) {
    val notes = listOfNotNull(
        R.string.history_mock.takeIf { mock },
        R.string.history_simulated_position.takeIf { simulatedPosition },
    )
    if (notes.isEmpty()) return
    Text(notes.map { stringResource(it) }.joinToString(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
}
