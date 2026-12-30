package it.artlens.mobile.profile

import androidx.annotation.RawRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import it.artlens.mobile.ActionButton
import it.artlens.mobile.R
import it.artlens.mobile.ScreenTitle
import it.artlens.mobile.WebLink

/** Who made what the app uses. The texts of the licenses are in the app, because some want to be distributed with it. */
@Composable
fun LicensesScreen(onBack: () -> Unit) = Scaffold(topBar = { ScreenTitle(stringResource(R.string.licenses_title), onBack) }) { insets ->
    Column(
        Modifier.fillMaxSize().padding(insets).verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Credits(R.string.map_title, MAP_CREDITS)
        Credits(R.string.licenses_models, MODEL_CREDITS)
        Credits(R.string.licenses_artworks, ARTWORK_CREDITS)
        Credits(R.string.licenses_libraries, LIBRARY_CREDITS)
        Heading(R.string.licenses_texts)
        LicenseText("Apache 2.0", R.raw.license_apache)
        LicenseText("BSD, MIT", R.raw.license_others)
    }
}

@Composable
private fun Credits(@StringRes title: Int, credits: List<Credit>) {
    Heading(title)
    credits.forEach {
        Column {
            Text(it.name, style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(it.use), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            WebLink(it.license ?: stringResource(R.string.licenses_every_image), it.url, MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun Heading(@StringRes text: Int) =
    Text(stringResource(text), Modifier.padding(top = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge)

/** Long, so it is closed until the user wants to read it. */
@Composable
private fun LicenseText(name: String, @RawRes file: Int) {
    var open by rememberSaveable { mutableStateOf(false) }
    ActionButton(name, { open = !open })
    if (!open) return
    val resources = LocalResources.current
    val text = remember(file) { resources.openRawResource(file).bufferedReader().use { it.readText() } }
    Text(text, style = MaterialTheme.typography.bodySmall)
}
