package it.artlens.mobile.testtools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import it.artlens.mobile.R
import it.artlens.mobile.location.CompassStatus
import it.artlens.mobile.location.Heading
import it.artlens.mobile.location.PositionStatus
import it.artlens.mobile.nearby.NearbyState
import it.artlens.mobile.nearby.PositionNotice
import kotlin.math.roundToInt

/** Invented position, or what the phone knows about the real one, and direction of the camera. */
@Composable
fun PositionPanel(state: NearbyState, onTestPlace: (TestPlace?) -> Unit, onPermission: () -> Unit) {
    val place = state.testPlace
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth().toggleable(place != null, role = Role.Switch) {
                onTestPlace(if (it) TestPlace.PANTHEON else null)
            },
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.place_switch), Modifier.weight(1f))
            Switch(place != null, onCheckedChange = null)
        }
        if (place != null) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TestPlace.entries.forEach {
                    FilterChip(it == place, onClick = { onTestPlace(it) }, label = { Text(stringResource(it.label)) })
                }
            }
            Text(stringResource(R.string.place_radius, place.area.radiusM.roundToInt()), style = MaterialTheme.typography.bodySmall)
        } else {
            PositionNotice(state.position, onPermission)
            (state.position as? PositionStatus.Ready)?.let { Text(stringResource(R.string.position_found, it.errorM.roundToInt())) }
        }
        CompassText(state.compass, state.heading)
    }
}

/** The number changes once a second. With a position it is from the geographic north, as the one sent with the photo. */
@Composable
private fun CompassText(status: CompassStatus, heading: Heading?) {
    val text = when (status) {
        CompassStatus.Missing -> stringResource(R.string.compass_missing)
        CompassStatus.Waiting -> stringResource(R.string.compass_waiting)
        CompassStatus.Unreliable -> stringResource(R.string.compass_unreliable)
        CompassStatus.NotHorizontal -> stringResource(R.string.compass_not_horizontal)
        is CompassStatus.Ready -> {
            val degrees = (heading?.degrees ?: status.direction.magneticDeg).roundToInt() % 360
            val error = status.direction.accuracyDeg?.let { stringResource(R.string.compass_error, it.roundToInt()) }.orEmpty()
            stringResource(R.string.compass_ready, degrees) + error
        }
    }
    Text(text, style = MaterialTheme.typography.bodySmall)
}
