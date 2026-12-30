package it.artlens.mobile.profile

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
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import it.artlens.mobile.ActionButton
import it.artlens.mobile.BuildConfig
import it.artlens.mobile.R
import it.artlens.mobile.ScreenTitle

/** Account of the user. The technical part is in the test tools. */
@Composable
fun ProfileScreen(email: String, onSignOut: () -> Unit, onLicenses: () -> Unit, onTestTools: () -> Unit, onBack: () -> Unit) = Scaffold(
    topBar = { ScreenTitle(stringResource(R.string.profile_title), onBack) },
) { insets ->
    Column(
        Modifier.fillMaxSize().padding(insets).verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Entry(stringResource(R.string.login_email), email)
        ActionButton(stringResource(R.string.profile_sign_out), onSignOut)
        Entry(stringResource(R.string.profile_language), stringResource(R.string.profile_language_of_phone))
        Entry(stringResource(R.string.profile_version), BuildConfig.VERSION_NAME)
        ActionButton(stringResource(R.string.licenses_title), onLicenses)
        ActionButton(stringResource(R.string.tools_title), onTestTools)
    }
}

@Composable
private fun Entry(name: String, value: String) = Column {
    Text(name, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    Text(value, style = MaterialTheme.typography.bodyLarge)
}
