package it.artlens.mobile.testscreen

import android.Manifest
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import it.artlens.mobile.location.PositionStatus
import it.artlens.mobile.location.askToTurnLocationOn
import it.artlens.mobile.openAppSettings
import kotlin.math.roundToInt

/** Says which position is used and helps to fix what is missing. Without position the photos can still be taken. */
@Composable
fun PositionPanel(state: RecognitionTestUiState, onTestPlace: (TestPlace?) -> Unit, onPermission: () -> Unit) {
    val place = state.testPlace
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth().toggleable(place != null, role = Role.Switch) {
                onTestPlace(if (it) TestPlace.PANTHEON else null)
            },
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Posizione finta, per le prove", Modifier.weight(1f))
            Switch(place != null, onCheckedChange = null)
        }
        if (place != null) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TestPlace.entries.forEach {
                    FilterChip(it == place, onClick = { onTestPlace(it) }, label = { Text(it.label) })
                }
            }
            Text(
                "POSIZIONE FINTA: ${place.label}, raggio ${place.area.radiusM.roundToInt()} m",
                color = MaterialTheme.colorScheme.error,
            )
        } else {
            RealPosition(state.position, onPermission)
        }
    }
}

@Composable
private fun RealPosition(status: PositionStatus, onPermission: () -> Unit) {
    val noPosition = "Senza posizione la foto va all'edge."
    when (status) {
        PositionStatus.NoPermission -> {
            Text("Manca il permesso della posizione. $noPosition")
            PermissionButton("Consenti la posizione", onPermission)
        }
        PositionStatus.Approximate -> {
            Text("Hai consentito solo la posizione approssimativa, che non basta. $noPosition")
            PermissionButton("Consenti quella precisa", onPermission)
        }
        PositionStatus.Off -> {
            Text("La posizione del telefono è spenta. $noPosition")
            TurnOnButton()
        }
        PositionStatus.Searching -> Text("Cerco la posizione…")
        is PositionStatus.Imprecise -> Text("Posizione troppo imprecisa. $noPosition")
        is PositionStatus.Ready -> {
            if (status.area.simulated) Text("POSIZIONE SIMULATA dal telefono", color = MaterialTheme.colorScheme.error)
            Text("Posizione trovata, errore stimato ${status.errorM.roundToInt()} m")
        }
    }
}

@Composable
private fun PermissionButton(text: String, onResult: () -> Unit) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    // Android shows its window at most twice: then only the settings are left.
    var onlySettings by rememberSaveable { mutableStateOf(false) }
    val request = rememberLauncherForActivityResult(RequestMultiplePermissions()) { granted ->
        onlySettings = granted[Manifest.permission.ACCESS_FINE_LOCATION] != true &&
            activity?.shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION) != true
        onResult()
    }
    OutlinedButton(
        onClick = {
            if (onlySettings) {
                context.openAppSettings()
            } else {
                request.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            }
        },
    ) { Text(if (onlySettings) "Apri le impostazioni" else text) }
}

@Composable
private fun TurnOnButton() {
    val context = LocalContext.current
    val window = rememberLauncherForActivityResult(StartIntentSenderForResult()) { }
    OutlinedButton(
        onClick = {
            askToTurnLocationOn(
                context,
                onWindow = { window.launch(IntentSenderRequest.Builder(it).build()) },
                onUnavailable = { context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) },
            )
        },
    ) { Text("Accendi la posizione") }
}
