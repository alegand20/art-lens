package it.artlens.mobile.testtools

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import it.artlens.mobile.ActionButton
import it.artlens.mobile.R
import it.artlens.mobile.ScreenTitle
import it.artlens.mobile.nearby.NearbyCatalog
import it.artlens.mobile.photo.PhotoUiState

/** For the tests, the measures and the demo: invented position, edge written by hand and numbers of the last photo. */
@Composable
fun TestToolsScreen(
    nearby: NearbyCatalog,
    photos: PhotoUiState,
    onPermission: () -> Unit,
    onPhotos: (List<Uri>) -> Unit,
    onMeasures: () -> Unit,
    onBack: () -> Unit,
) {
    val picker = rememberLauncherForActivityResult(PickMultipleVisualMedia()) { if (it.isNotEmpty()) onPhotos(it) }
    val state by nearby.state.collectAsStateWithLifecycle()
    val canChange = state.canChangeCatalog(photos.analyzing)
    Scaffold(topBar = { ScreenTitle(stringResource(R.string.tools_title), onBack) }) { insets ->
        Column(
            Modifier.fillMaxSize().padding(insets).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Section(stringResource(R.string.tools_position)) { PositionPanel(state, nearby::useTestPlace, onPermission) }
            Section(stringResource(R.string.tools_edge)) {
                NodeText(state)
                EdgePanel(state.manualEdge, enabled = canChange, nearby::useEdge, nearby::removeEdge)
            }
            Section(stringResource(R.string.tools_catalog)) { CatalogPanel(state, canChange, nearby::refreshCatalog) }
            Section(stringResource(R.string.measure_title)) { ActionButton(stringResource(R.string.measure_open), onMeasures) }
            Section(stringResource(R.string.tools_last_photo)) {
                ActionButton(
                    stringResource(R.string.tools_more_photos),
                    { picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) },
                    enabled = photos.canTakePhotos,
                )
                if (photos.results.isEmpty()) Text(stringResource(R.string.result_none))
                photos.results.forEach { PhotoDetails(it) }
            }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    HorizontalDivider()
    Text(title, style = MaterialTheme.typography.titleMedium)
    content()
}
