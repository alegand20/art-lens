package it.artlens.mobile.nearby

import android.Manifest
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import it.artlens.mobile.ActionButton
import it.artlens.mobile.R
import it.artlens.mobile.location.PositionStatus
import it.artlens.mobile.location.askToTurnLocationOn
import it.artlens.mobile.openAppSettings

/**
 * What is missing to know the position, with the button to fix it. Nothing when the position is ready.
 *
 * @param why what the position is for.
 */
@Composable
fun PositionNotice(
    status: PositionStatus,
    onPermission: () -> Unit,
    @StringRes why: Int = R.string.position_no_permission,
) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    when (status) {
        PositionStatus.NoPermission -> {
            Text(stringResource(why))
            PermissionButton(R.string.position_allow, onPermission)
        }
        PositionStatus.Approximate -> {
            Text(stringResource(R.string.position_approximate))
            PermissionButton(R.string.position_allow_precise, onPermission)
        }
        PositionStatus.Off -> {
            Text(stringResource(R.string.position_off))
            TurnOnButton()
        }
        PositionStatus.Searching -> Text(stringResource(R.string.position_searching))
        is PositionStatus.Imprecise -> Text(stringResource(R.string.position_imprecise))
        is PositionStatus.Ready -> Unit
    }
}

@Composable
private fun PermissionButton(@StringRes text: Int, onResult: () -> Unit) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    // Android shows its window at most twice: then only the settings are left.
    var onlySettings by rememberSaveable { mutableStateOf(false) }
    val request = rememberLauncherForActivityResult(RequestMultiplePermissions()) { granted ->
        onlySettings = granted[Manifest.permission.ACCESS_FINE_LOCATION] != true &&
            activity?.shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION) != true
        onResult()
    }
    ActionButton(
        stringResource(if (onlySettings) R.string.open_settings else text),
        onClick = {
            if (onlySettings) {
                context.openAppSettings()
            } else {
                request.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            }
        },
    )
}

@Composable
private fun TurnOnButton() {
    val context = LocalContext.current
    val window = rememberLauncherForActivityResult(StartIntentSenderForResult()) { }
    ActionButton(
        stringResource(R.string.position_turn_on),
        onClick = {
            askToTurnLocationOn(
                context,
                onWindow = { window.launch(IntentSenderRequest.Builder(it).build()) },
                onUnavailable = { context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) },
            )
        },
    )
}
