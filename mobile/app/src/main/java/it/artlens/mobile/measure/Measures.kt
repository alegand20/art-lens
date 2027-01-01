package it.artlens.mobile.measure

import android.app.Application
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.util.Log
import it.artlens.mobile.BuildConfig
import it.artlens.mobile.catalog.EdgeApi
import it.artlens.mobile.catalog.LocalCatalog
import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.catalog.isMockNode
import it.artlens.mobile.catalog.toLocalCatalog
import it.artlens.mobile.catalog.toRows
import it.artlens.mobile.location.SearchArea
import it.artlens.mobile.network.ApiException
import it.artlens.mobile.network.networkKind
import it.artlens.mobile.nodes.CloudApi
import it.artlens.mobile.nodes.EdgeNode
import it.artlens.mobile.photo.DirectToEdge
import it.artlens.mobile.photo.PhotoPipeline
import it.artlens.mobile.photo.PhotoRecognizer
import it.artlens.mobile.photo.PhotoResult
import it.artlens.mobile.search.PhotoSearch
import it.artlens.mobile.search.SearchAnswer
import it.artlens.mobile.search.SearchFailure
import it.artlens.mobile.search.SearchRequest
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.math.ceil
import kotlin.time.Duration.Companion.nanoseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

/** Why nothing started, or why a session stopped. */
sealed interface MeasureProblem {
    data class Server(val problem: ApiException) : MeasureProblem

    /** The artworks are not the ones of the beginning: a new session is needed. */
    data class CatalogChanged(val from: Long?, val to: Long?) : MeasureProblem

    /** @property detail in English, for who prepares the dataset. */
    data class WrongDataset(val detail: String) : MeasureProblem

    /** For example no space left. */
    data object Files : MeasureProblem
}

/**
 * To be confirmed by the user before anything is sent.
 *
 * @property resumed null for a new session.
 * @property photos still to do.
 * @property redo true when they are the ones with a technical problem of a finished session.
 */
class MeasurePlan(val start: SessionStart, val resumed: MeasureSession?, val photos: Int, val redo: Boolean = false)

data class MeasureState(
    val loaded: Boolean = false,
    val dataset: Dataset? = null,
    /** All of them, from the oldest. */
    val sessions: List<MeasureSession> = emptyList(),
    /** Importing, or asking the edge before the confirmation. */
    val busy: Boolean = false,
    val plan: MeasurePlan? = null,
    /** Id of the session that is running. */
    val running: String? = null,
    val currentPhoto: String? = null,
    /** True after "pause", until the current photo is finished. */
    val pausing: Boolean = false,
    val problem: MeasureProblem? = null,
) {
    fun last(configuration: Configuration): MeasureSession? = sessions.lastOrNull { it.start.configuration == configuration }

    fun canResume(session: MeasureSession, userId: String?): Boolean = session.closed == null && isSame(session, userId)

    fun canRedo(session: MeasureSession, userId: String?): Boolean =
        session.closed != null && !session.catalogChanged && session.failed.isNotEmpty() && isSame(session, userId)

    /** Other photos or another user would mix different things. */
    private fun isSame(session: MeasureSession, userId: String?) = session.start.datasetId == dataset?.id && session.start.userId == userId
}

/**
 * Runs the photos of a dataset through the same path of the photos of the user, and saves times and bytes. Nothing goes in
 * the history of the user.
 *
 * @param client its connections are shared, the count of the bytes is not.
 * @param recognizer null until the model is in memory.
 * @param nodesFor edges for an area, in order of preference. A session uses only the first one.
 */
class Measures(
    private val application: Application,
    private val scope: CoroutineScope,
    client: OkHttpClient,
    private val token: suspend (refresh: Boolean) -> String?,
    private val recognizer: () -> PhotoRecognizer?,
    private val nodesFor: suspend (SearchArea) -> List<EdgeNode>,
    private val userId: () -> String?,
) {
    private val cloudUrl = BuildConfig.CLOUD_URL.toHttpUrl()
    private val traffic = Traffic(cloudUrl)
    private val client = client.newBuilder().eventListener(traffic).build()
    private val cloud = CloudApi(cloudUrl, this.client, token = token)
    private val pipeline = PhotoPipeline(PhotoSearch(cloud, { edge(it.url) }, cloudAfterEdge = false))
    private val folder = File(application.noBackupFilesDir, "measures")
    private val store = SessionStore(File(folder, "sessions"))
    private val _state = MutableStateFlow(MeasureState())
    val state: StateFlow<MeasureState> = _state.asStateFlow()
    private var job: Job? = null

    init {
        scope.launch {
            val (dataset, sessions) = withContext(Dispatchers.IO) { readDataset(datasetFolder) to store.read() }
            _state.update { it.copy(loaded = true, dataset = dataset, sessions = sessions) }
        }
    }

    private val datasetFolder get() = File(folder, "dataset")

    fun importZip(zip: Uri) = whenFree {
        try {
            val dataset = withContext(Dispatchers.IO) {
                folder.mkdirs()
                importDataset(application.contentResolver.openInputStream(zip) ?: throw IOException("The file was not opened"), datasetFolder)
            }
            _state.update { it.copy(dataset = dataset) }
        } catch (e: DatasetException) {
            _state.update { it.copy(problem = MeasureProblem.WrongDataset(e.message.orEmpty())) }
        } catch (e: IOException) {
            Log.w(TAG, "measure dataset not imported", e)
            _state.update { it.copy(problem = MeasureProblem.Files) }
        }
    }

    /**
     * Asks the edge which one it is and its catalogue, then leaves a [MeasurePlan] to be confirmed.
     *
     * @param resumed null for a new session, a finished one to redo the photos with an error.
     */
    fun prepare(configuration: Configuration, resumed: MeasureSession?) = whenFree {
        val dataset = _state.value.dataset ?: return@whenFree
        val user = userId() ?: return@whenFree
        try {
            val plan = if (resumed != null) {
                val version = resumed.start.nodeUrl?.let { check(it.toHttpUrl()).catalogVersion }
                if (version != resumed.start.catalogVersion) {
                    _state.update { it.copy(problem = MeasureProblem.CatalogChanged(resumed.start.catalogVersion, version)) }
                    return@whenFree
                }
                val redo = resumed.closed != null
                MeasurePlan(resumed.start, resumed, if (redo) resumed.failed.size else dataset.samples.count { !resumed.isDone(it.id) }, redo)
            } else {
                val node = if (configuration.needsNode) nodesFor(CHECK_AREA).firstOrNull() ?: throw ApiException.NoNode() else null
                MeasurePlan(newSession(configuration, dataset, user, node?.url, node?.let { check(it.url) }), null, dataset.samples.size)
            }
            _state.update { it.copy(plan = plan) }
        } catch (e: ApiException) {
            _state.update { it.copy(problem = MeasureProblem.Server(e)) }
        }
    }

    private fun newSession(configuration: Configuration, dataset: Dataset, user: String, node: HttpUrl?, catalog: LocalCatalog?): SessionStart {
        val now = Instant.now()
        return SessionStart(
            id = "${SESSION_TIME.format(now)}-${configuration.label}",
            configuration = configuration,
            datasetVersion = dataset.version,
            datasetId = dataset.id,
            startedAt = now.truncatedTo(ChronoUnit.SECONDS).toString(),
            appVersion = BuildConfig.VERSION_NAME,
            device = "${Build.MANUFACTURER} ${Build.MODEL}",
            userId = user,
            // The name that the edge gives itself: the address may be private.
            nodeId = catalog?.nodeId,
            nodeUrl = node?.toString(),
            catalogVersion = catalog?.catalogVersion,
            mock = (catalog != null && isMockNode(catalog.nodeId)) || (configuration.usesCloud && cloud.isMock),
        )
    }

    private suspend fun check(node: HttpUrl): LocalCatalog =
        edge(node).nearbyArtworks(CHECK_AREA.center, CHECK_AREA.radiusM.toInt(), limit = 1).toRows(Instant.now()).toLocalCatalog()

    fun forgetPlan() = _state.update { it.copy(plan = null) }

    /** After the confirmation. */
    fun start(plan: MeasurePlan) {
        val dataset = _state.value.dataset ?: return
        val recognizer = recognizer() ?: return
        if (_state.value.running != null) return
        _state.update { it.copy(plan = null, problem = null, pausing = false, running = plan.start.id) }
        job = scope.launch {
            try {
                val old = plan.resumed
                val session = when {
                    old == null -> withContext(Dispatchers.IO) { store.create(plan.start) }.also(::show)
                    plan.redo -> save(old, MeasureEvent.Reopened(Instant.now().truncatedTo(ChronoUnit.SECONDS).toString()))
                    else -> old
                }
                val path = Path(dataset, recognizer, plan.start.nodeUrl?.toHttpUrl())
                val runner = MeasureRunner(path, traffic, application::networkKind, { SystemClock.elapsedRealtimeNanos().nanoseconds }, ::save)
                Log.i(TAG, "measure session=${plan.start.id} node=${plan.start.nodeId} catalog=${plan.start.catalogVersion} photos=${plan.photos} redo=${plan.redo} mock=${plan.start.mock}")
                runner.run(session, dataset.samples, pause = { _state.value.pausing })
            } catch (e: MeasureStopped) {
                Log.w(TAG, "measure session=${plan.start.id} stopped: ${e.message}")
                _state.update { it.copy(problem = MeasureProblem.Server(e.problem)) }
            } catch (e: IOException) {
                Log.e(TAG, "measure session=${plan.start.id} cannot be saved", e)
                _state.update { it.copy(problem = MeasureProblem.Files) }
            } finally {
                _state.update { it.copy(running = null, currentPhoto = null, pausing = false) }
            }
        }
    }

    /** After the current photo, so that it is not sent for nothing. */
    fun pause() = _state.update { it.copy(pausing = it.running != null) }

    /** At once: Android can freeze an app that is not visible, and the times would be wrong. */
    fun stop() {
        job?.cancel()
    }

    /** The photo where the session stopped becomes an error, and the next ones can go on. */
    fun skip(session: MeasureSession) = whenFree(keepProblem = true) {
        val sample = _state.value.dataset?.samples?.find { it.id == session.pending?.sampleId } ?: return@whenFree
        val row = session.skipped(sample, (_state.value.problem as? MeasureProblem.Server)?.problem) ?: return@whenFree
        save(session, MeasureEvent.Finished(row))
        _state.update { it.copy(problem = null) }
    }

    fun export(file: Uri) = whenFree {
        try {
            withContext(Dispatchers.IO) {
                val output = application.contentResolver.openOutputStream(file, "wt") ?: throw IOException("The file was not opened")
                output.use { it.write(_state.value.sessions.toCsv().encodeToByteArray()) }
            }
        } catch (e: IOException) {
            Log.w(TAG, "measure results not exported", e)
            _state.update { it.copy(problem = MeasureProblem.Files) }
        }
    }

    private suspend fun save(session: MeasureSession, event: MeasureEvent): MeasureSession = withContext(NonCancellable) {
        val saved = withContext(Dispatchers.IO) { store.add(session, event) }
        show(saved)
        if (event is MeasureEvent.Started) _state.update { it.copy(currentPhoto = event.sampleId) }
        if (event is MeasureEvent.Finished) {
            val row = event.row
            Log.i(TAG, "measure sample=${row.sampleId} request_id=${row.requestId} status=${row.status} resolved_by=${row.resolvedBy} total_ms=${row.totalMs?.toLong()}")
        }
        saved
    }

    private fun show(session: MeasureSession) = _state.update { state ->
        val old = state.sessions.indexOfFirst { it.start.id == session.start.id }
        state.copy(sessions = if (old < 0) state.sessions + session else state.sessions.toMutableList().apply { this[old] = session })
    }

    private fun whenFree(keepProblem: Boolean = false, work: suspend () -> Unit) {
        val state = _state.value
        if (!state.loaded || state.busy || state.running != null) return
        _state.update { it.copy(busy = true, problem = if (keepProblem) it.problem else null) }
        scope.launch {
            try {
                work()
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    private fun edge(url: HttpUrl) = EdgeApi(url, client, token = token)

    /** The same code of the photos of the user. Only photo, position and direction come from the dataset. */
    private inner class Path(private val dataset: Dataset, private val recognizer: PhotoRecognizer, private val node: HttpUrl?) : PhotoPath {
        private val nodes = listOfNotNull(node?.let { EdgeNode("measure", PointDto(0.0, 0.0), Double.POSITIVE_INFINITY, it) })

        override suspend fun catalog(area: SearchArea): LocalCatalog =
            edge(node!!).nearbyArtworks(area.center, ceil(area.radiusM).toInt()).toRows(Instant.now()).toLocalCatalog()

        override suspend fun catalogVersion(): Long? = node?.let { check(it).catalogVersion }

        override suspend fun compare(sample: Sample, catalog: LocalCatalog?, capturedAt: Instant): PhotoResult =
            pipeline.compare(
                number(sample), { read(sample) }, recognizer, catalog, sample.area, sample.heading,
                direct = if (sample.area == null) DirectToEdge.PICTURE else null, capturedAt,
            )

        override suspend fun search(sample: Sample, request: SearchRequest, resumed: SearchFailure?): SearchAnswer =
            pipeline.ask(number(sample), { read(sample) }, request, { nodes }, resumed).answer

        private fun number(sample: Sample) = dataset.samples.indexOf(sample) + 1

        private suspend fun read(sample: Sample) = withContext(Dispatchers.IO) { sample.image.readBytes() }
    }

    private companion object {
        const val TAG = "RecognitionTest"
        val SESSION_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC)

        /** Centre of Rome: here only the name of the edge and the version of its catalogue matter. */
        val CHECK_AREA = SearchArea(PointDto(41.8967, 12.4822), radiusM = 300.0, errorM = 0.0, simulated = true)
    }
}
