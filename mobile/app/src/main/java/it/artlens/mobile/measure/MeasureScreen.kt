package it.artlens.mobile.measure

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import it.artlens.mobile.ActionButton
import it.artlens.mobile.R
import it.artlens.mobile.ScreenTitle
import it.artlens.mobile.network.ApiException
import it.artlens.mobile.photo.reason
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Runs a dataset in the configurations to compare and saves the results. @param ready false while the app is doing something else. */
@Composable
fun MeasureScreen(measures: Measures, userId: String?, ready: Boolean, onBack: () -> Unit) {
    val state by measures.state.collectAsStateWithLifecycle()
    val importer = rememberLauncherForActivityResult(OpenDocument()) { it?.let(measures::importZip) }
    val exporter = rememberLauncherForActivityResult(CreateDocument("text/csv")) { it?.let(measures::export) }
    val free = state.loaded && !state.busy && state.running == null
    val running = state.sessions.find { it.start.id == state.running }
    BackHandler(enabled = state.running != null) { measures.pause() }
    Scaffold(topBar = { ScreenTitle(stringResource(R.string.measure_title), onBack.takeIf { state.running == null }) }) { insets ->
        Column(
            Modifier.fillMaxSize().padding(insets).verticalScroll(rememberScrollState()).padding(16.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            state.problem?.let { Text(it.text(), color = MaterialTheme.colorScheme.error) }
            if (state.running != null) {
                if (running != null) Running(running, state, measures::pause)
                return@Column
            }
            Title(R.string.measure_dataset)
            val dataset = state.dataset
            Text(
                if (dataset == null) stringResource(R.string.measure_no_dataset)
                else stringResource(R.string.measure_dataset_info, dataset.version, dataset.samples.size),
            )
            ActionButton(stringResource(R.string.measure_import), { importer.launch(ZIP_TYPES) }, main = dataset == null, enabled = free)
            if (dataset != null) {
                Configuration.entries.forEach { configuration ->
                    ConfigurationPanel(
                        configuration,
                        state,
                        userId,
                        enabled = free && ready && userId != null,
                        onPrepare = { resumed -> measures.prepare(configuration, resumed) },
                        onSkip = measures::skip,
                    )
                }
            }
            if (state.sessions.any { it.rows.isNotEmpty() }) {
                Title(R.string.measure_results)
                ActionButton(stringResource(R.string.measure_export), { exporter.launch(fileName()) }, enabled = free)
            }
        }
    }
    state.plan?.let { plan ->
        ConfirmDialog(plan, again = plan.resumed == null && state.last(plan.start.configuration) != null, { measures.start(plan) }, measures::forgetPlan)
    }
}

@Composable
private fun Title(@StringRes text: Int) {
    HorizontalDivider()
    Text(stringResource(text), style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun Running(session: MeasureSession, state: MeasureState, onPause: () -> Unit) {
    KeepScreenOn()
    val total = state.dataset?.samples?.size ?: return
    Text(session.start.configuration.label, style = MaterialTheme.typography.titleMedium)
    if (session.start.mock) Text(stringResource(R.string.measure_mock), color = MaterialTheme.colorScheme.error)
    LinearProgressIndicator(progress = { session.rows.size / total.toFloat() }, Modifier.fillMaxWidth())
    Text(stringResource(R.string.measure_progress, session.rows.size, total))
    state.currentPhoto?.let { Text(stringResource(R.string.measure_current, it)) }
    Text(stringResource(R.string.measure_keep_open), style = MaterialTheme.typography.bodyMedium)
    ActionButton(stringResource(if (state.pausing) R.string.measure_pausing else R.string.measure_pause), onPause, enabled = !state.pausing)
}

/** Android closes the network of a phone with the screen off. */
@Composable
private fun KeepScreenOn() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
}

@Composable
private fun ConfigurationPanel(
    configuration: Configuration,
    state: MeasureState,
    userId: String?,
    enabled: Boolean,
    onPrepare: (MeasureSession?) -> Unit,
    onSkip: (MeasureSession) -> Unit,
) {
    val last = state.last(configuration)
    val resumable = last?.takeIf { state.canResume(it, userId) }
    val redoable = last?.takeIf { state.canRedo(it, userId) }
    HorizontalDivider()
    Text(configuration.label, style = MaterialTheme.typography.titleMedium)
    Text(stringResource(configuration.explanation()), style = MaterialTheme.typography.bodyMedium)
    if (last != null) {
        // The dataset may have changed in the meantime: then the total is not known any more.
        val total = if (last.start.datasetId == state.dataset?.id) state.dataset.samples.size else last.rows.size
        Text(stringResource(R.string.measure_progress, last.rows.size, total))
        if (last.failed.isNotEmpty()) {
            Text(stringResource(R.string.measure_failed, last.failed.joinToString { it.sampleId }), color = MaterialTheme.colorScheme.error)
        }
        if (last.start.mock) Text(stringResource(R.string.measure_mock), color = MaterialTheme.colorScheme.error)
        if (last.catalogChanged) Text(catalogChanged(last.start.catalogVersion, last.closed?.catalogVersion), color = MaterialTheme.colorScheme.error)
    }
    if (resumable != null) {
        ActionButton(stringResource(R.string.measure_resume), { onPrepare(resumable) }, main = true, enabled = enabled)
        resumable.pending?.let { ActionButton(stringResource(R.string.measure_skip, it.sampleId), { onSkip(resumable) }, enabled = enabled) }
    }
    if (redoable != null) ActionButton(stringResource(R.string.measure_redo), { onPrepare(redoable) }, main = true, enabled = enabled)
    ActionButton(stringResource(if (last == null) R.string.measure_start else R.string.measure_again), { onPrepare(null) }, enabled = enabled)
}

@StringRes
private fun Configuration.explanation(): Int = when (this) {
    Configuration.PHONE_ONLY -> R.string.measure_phone_only
    Configuration.DINOV2_MEGALOC -> R.string.measure_dinov2
    Configuration.SIFT -> R.string.measure_sift
    Configuration.CLOUD_ONLY -> R.string.measure_cloud_only
}

/** Nothing is sent before this. @param again true when the old session is not used. */
@Composable
private fun ConfirmDialog(plan: MeasurePlan, again: Boolean, onStart: () -> Unit, onCancel: () -> Unit) {
    val start = plan.start
    val lines = buildList {
        if (start.nodeId != null && start.catalogVersion != null) {
            add(stringResource(R.string.measure_confirm_node, start.nodeId, start.catalogVersion))
        }
        add(stringResource(R.string.measure_confirm_photos, plan.photos))
        if (start.configuration.usesEdge) add(stringResource(R.string.measure_confirm_mode))
        if (start.mock) {
            add(stringResource(R.string.measure_mock))
        } else if (start.configuration.usesCloud) {
            add(stringResource(R.string.measure_confirm_gemini, plan.photos))
        }
        if (again) add(stringResource(R.string.measure_confirm_again))
        if (plan.redo) add(stringResource(R.string.measure_confirm_redo))
    }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.measure_confirm_title, start.configuration.label)) },
        text = { Text(lines.joinToString("\n\n"), Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = { TextButton(onStart) { Text(stringResource(if (plan.resumed == null || plan.redo) R.string.measure_start else R.string.measure_resume)) } },
        dismissButton = { TextButton(onCancel) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun MeasureProblem.text(): String = when (this) {
    is MeasureProblem.Server -> when (problem) {
        is ApiException.NoNode -> stringResource(R.string.catalog_no_node)
        is ApiException.CloudUnreachable -> stringResource(R.string.measure_no_answer_from_cloud)
        is ApiException.Unavailable if problem.busy -> stringResource(R.string.measure_busy)
        else -> stringResource(R.string.measure_server, stringResource(problem.reason()))
    }
    is MeasureProblem.CatalogChanged -> catalogChanged(from, to)
    is MeasureProblem.WrongDataset -> stringResource(R.string.measure_wrong_dataset, detail)
    MeasureProblem.Files -> stringResource(R.string.measure_files)
}

@Composable
private fun catalogChanged(from: Long?, to: Long?) = stringResource(R.string.measure_catalog_changed, from.toString(), to.toString())

private fun fileName() = "art-lens-measures-${DateTimeFormatter.ofPattern("yyyyMMdd-HHmm").format(LocalDateTime.now())}.csv"

/** Some phones give a ZIP the second or the third name. */
private val ZIP_TYPES = arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")
