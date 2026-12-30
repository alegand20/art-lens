package it.artlens.mobile.photo

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import it.artlens.mobile.InventedNote
import it.artlens.mobile.R
import it.artlens.mobile.recognition.CaptureMode
import it.artlens.mobile.search.SearchStep

/** Who is looking at the photo now, and who already did. @param result null while the phone is still working on it. */
@Composable
fun Waiting(result: PhotoResult?) = PictureAndText({ PhotoBox(result) }) {
    InventedNote(result?.mock == true, result?.simulatedPosition == true)
    Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        result.waitingSteps().forEach { Step(it, result) }
    }
}

@Composable
private fun Step(step: WaitingStep, result: PhotoResult?) =
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        if (step.running) {
            CircularProgressIndicator(Modifier.size(28.dp))
        } else {
            Icon(painterResource(R.drawable.check), contentDescription = null, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Column {
            Text(stringResource(step.who.label()), style = MaterialTheme.typography.titleMedium)
            Text(stepText(step, result), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

@StringRes
private fun Searcher.label(): Int = when (this) {
    Searcher.PHONE -> R.string.searcher_phone
    Searcher.EDGE -> R.string.searcher_edge
    Searcher.CLOUD -> R.string.searcher_cloud
}

@Composable
private fun stepText(step: WaitingStep, result: PhotoResult?): String = when (step.who) {
    Searcher.PHONE -> if (result == null) stringResource(R.string.step_phone) else phoneText(result)
    Searcher.EDGE -> stringResource(if (step.running) R.string.step_edge else R.string.step_no_result)
    Searcher.CLOUD -> {
        val waiting = (result?.search as? SearchState.Running)?.step == SearchStep.WAITING_FOR_CLOUD
        stringResource(if (waiting) R.string.step_cloud_waiting else R.string.step_cloud)
    }
}

/** Why the phone was not enough. */
@Composable
private fun phoneText(result: PhotoResult): String {
    val excluded = result.request?.excluded.orEmpty()
    return when {
        excluded.isNotEmpty() -> stringResource(R.string.result_excluded, excluded.joinToString { it.name })
        result.direct != null -> stringResource(result.direct.label())
        result.request?.mode == CaptureMode.IMAGE_ONLY -> stringResource(R.string.direct_picture)
        else -> stringResource(R.string.step_phone_not_sure)
    }
}

@StringRes
fun DirectToEdge.label(): Int = when (this) {
    DirectToEdge.PICTURE -> R.string.direct_picture
    DirectToEdge.GALLERY -> R.string.direct_gallery
    DirectToEdge.NO_POSITION -> R.string.direct_no_position
    DirectToEdge.NOTHING_NEARBY -> R.string.direct_nothing_nearby
    DirectToEdge.OTHER_MODEL -> R.string.direct_other_model
}
