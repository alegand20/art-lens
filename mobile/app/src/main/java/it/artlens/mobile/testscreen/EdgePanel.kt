package it.artlens.mobile.testscreen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import it.artlens.mobile.ActionButton
import it.artlens.mobile.R
import okhttp3.HttpUrl

/**
 * Address of an edge written by hand, when the cloud does not have it.
 *
 * @param onUse false when the address cannot be used.
 */
@Composable
fun EdgePanel(edge: HttpUrl?, enabled: Boolean, onUse: (String) -> Boolean, onRemove: () -> Unit) {
    var writing by rememberSaveable { mutableStateOf(false) }
    if (edge == null) {
        ActionButton(stringResource(R.string.edge_write), { writing = true }, enabled = enabled)
    } else {
        Column {
            Text(stringResource(R.string.edge_in_use, edge.host))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionButton(stringResource(R.string.edge_change), { writing = true }, Modifier.weight(1f), enabled = enabled)
                ActionButton(stringResource(R.string.edge_remove), onRemove, Modifier.weight(1f), enabled = enabled)
            }
        }
    }
    if (writing) EdgeDialog(edge?.toString().orEmpty(), onUse, onClose = { writing = false })
}

@Composable
private fun EdgeDialog(current: String, onUse: (String) -> Boolean, onClose: () -> Unit) {
    var address by rememberSaveable { mutableStateOf(current) }
    var wrong by rememberSaveable { mutableStateOf(false) }
    val use = { if (onUse(address)) onClose() else wrong = true }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.edge_address)) },
        text = {
            OutlinedTextField(
                address,
                {
                    address = it
                    wrong = false
                },
                placeholder = { Text("https://") },
                supportingText = { Text(stringResource(if (wrong) R.string.edge_wrong else R.string.edge_explanation)) },
                isError = wrong,
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { use() }),
                singleLine = true,
            )
        },
        confirmButton = { TextButton(use) { Text(stringResource(R.string.edge_use)) } },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
    )
}
