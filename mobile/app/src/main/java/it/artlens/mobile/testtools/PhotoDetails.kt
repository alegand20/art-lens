package it.artlens.mobile.testtools

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import it.artlens.mobile.R
import it.artlens.mobile.photo.DirectToEdge
import it.artlens.mobile.photo.PhotoReport
import it.artlens.mobile.photo.PhotoResult
import it.artlens.mobile.photo.SearchState
import it.artlens.mobile.recognition.LocalDecision
import it.artlens.mobile.recognition.PhotoQuality
import java.util.Locale

/** Numbers of one photo, for the measures. They can be copied. */
@Composable
fun PhotoDetails(result: PhotoResult) = SelectionContainer {
    val locale = LocalConfiguration.current.locales[0]
    Column {
        Text(stringResource(R.string.result_photo, result.number), style = MaterialTheme.typography.titleSmall)
        if (result.simulatedPosition) {
            Text(stringResource(R.string.history_simulated_position), color = MaterialTheme.colorScheme.error)
        }
        result.request?.let {
            Small("request_id: ${it.requestId}")
            Small("mode: ${it.mode.contractName}")
        }
        result.quality?.let {
            val sharpness = it.sharpness?.decimals(locale) ?: stringResource(R.string.details_not_measurable)
            Small(stringResource(R.string.details_quality, sharpness, PhotoQuality.MIN_SHARPNESS.decimals(locale), it.light, PhotoQuality.MIN_LIGHT))
        }
        result.direct?.let { Small(stringResource(it.label())) }
        result.report?.let { Report(it, locale) }
        when (val search = result.search) {
            is SearchState.Answered -> {
                Small(stringResource(R.string.details_answer, search.answer.resolvedBy, search.time.inWholeMilliseconds))
                if (search.answer.mock) Text(stringResource(R.string.history_mock), color = MaterialTheme.colorScheme.error)
            }
            // The message is the one of the log.
            is SearchState.Failed -> search.failure?.let { Small(stringResource(R.string.details_failure, it.message.orEmpty())) }
            else -> Unit
        }
    }
}

@Composable
private fun Report(report: PhotoReport, locale: Locale) {
    Small(stringResource(R.string.details_phone, stringResource(report.decision.label())))
    report.ranking.take(3).forEachIndexed { index, artwork -> Small("${index + 1}. ${artwork.name}: ${artwork.similarity.decimals(locale)}") }
    Small(stringResource(R.string.details_time, report.totalTime.inWholeMilliseconds, report.embedTime.inWholeMilliseconds))
}

@Composable
private fun Small(text: String) = Text(text, style = MaterialTheme.typography.bodySmall)

private fun Float.decimals(locale: Locale): String = "%.2f".format(locale, this)

@StringRes
private fun DirectToEdge.label(): Int = when (this) {
    DirectToEdge.PICTURE -> R.string.direct_picture
    DirectToEdge.GALLERY -> R.string.direct_gallery
    DirectToEdge.NO_POSITION -> R.string.direct_no_position
    DirectToEdge.NOTHING_NEARBY -> R.string.direct_nothing_nearby
    DirectToEdge.OTHER_MODEL -> R.string.direct_other_model
}

@StringRes
private fun LocalDecision.label(): Int = when (this) {
    is LocalDecision.Recognized -> R.string.decision_recognized
    is LocalDecision.AskEdge -> when (reason) {
        LocalDecision.Reason.NO_CANDIDATES -> R.string.decision_no_candidates
        LocalDecision.Reason.WEAK_MATCH -> R.string.decision_weak
        LocalDecision.Reason.AMBIGUOUS -> R.string.decision_ambiguous
        LocalDecision.Reason.INCOMPLETE_LIST -> R.string.decision_incomplete
    }
}
