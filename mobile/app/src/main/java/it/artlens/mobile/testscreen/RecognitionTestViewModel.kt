package it.artlens.mobile.testscreen

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import android.util.Size
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import it.artlens.mobile.BuildConfig
import it.artlens.mobile.auth.User
import it.artlens.mobile.auth.accounts
import it.artlens.mobile.camera.Shot
import it.artlens.mobile.catalog.CatalogDatabase
import it.artlens.mobile.catalog.CatalogRepository
import it.artlens.mobile.catalog.EdgeApi
import it.artlens.mobile.catalog.LocalCatalog
import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.history.HistoryNote
import it.artlens.mobile.history.appHistory
import it.artlens.mobile.location.AndroidCompassSource
import it.artlens.mobile.location.CameraDirection
import it.artlens.mobile.location.CompassStatus
import it.artlens.mobile.location.CompassTracker
import it.artlens.mobile.location.GoogleLocationSource
import it.artlens.mobile.location.Heading
import it.artlens.mobile.location.PositionStatus
import it.artlens.mobile.location.PositionTracker
import it.artlens.mobile.location.SearchArea
import it.artlens.mobile.location.magneticDeclinationDeg
import it.artlens.mobile.location.needsNewCatalog
import it.artlens.mobile.location.towards
import it.artlens.mobile.location.within
import it.artlens.mobile.network.ApiException
import it.artlens.mobile.nodes.CloudApi
import it.artlens.mobile.nodes.EdgeNode
import it.artlens.mobile.nodes.NodeChoice
import it.artlens.mobile.nodes.NodeDirectory
import it.artlens.mobile.nodes.manualNode
import it.artlens.mobile.nodes.parseEdgeAddress
import it.artlens.mobile.recognition.CaptureMode
import it.artlens.mobile.recognition.ImageEmbedder
import it.artlens.mobile.recognition.LocalDecision
import it.artlens.mobile.recognition.PhotoQuality
import it.artlens.mobile.recognition.decodeReduced
import it.artlens.mobile.recognition.measureQuality
import it.artlens.mobile.search.ArtworkName
import it.artlens.mobile.search.PhotoSearch
import it.artlens.mobile.search.SearchAnswer
import it.artlens.mobile.search.SearchFailure
import it.artlens.mobile.search.SearchRequest
import it.artlens.mobile.search.SearchStep
import it.artlens.mobile.search.uploadJpeg
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.opencv.android.OpenCVLoader
import org.opencv.core.CvException
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.ByteBuffer
import java.time.Instant
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTimedValue

/** Why a photo goes to the edge without any comparison on the phone. */
enum class DirectToEdge { PICTURE, GALLERY, NO_POSITION, NOTHING_NEARBY, OTHER_MODEL }

/** What happens to a photo sent to the edges and to the cloud. */
sealed interface SearchState {
    /** The photo is not good and nobody received it: the user decides. */
    data object Paused : SearchState

    data class Running(val step: SearchStep) : SearchState
    data object Cancelled : SearchState
    data class Answered(val answer: SearchAnswer, val time: Duration) : SearchState

    /**
     * It does not mean that the artwork is unknown.
     *
     * @property failure null when the photo could not be read.
     */
    data class Failed(val reason: String, val canRetry: Boolean, val failure: SearchFailure?) : SearchState
}

/**
 * Exactly one of [report], [direct] and [error] is not null.
 *
 * @property request question for the edges and the cloud, ready also when the phone recognized the photo. Null only after an error.
 * @property quality null when it could not be measured.
 * @property search null when the phone was enough.
 */
data class PhotoResult(
    val number: Int,
    val thumbnail: Bitmap?,
    val simulatedPosition: Boolean = false,
    val report: PhotoReport? = null,
    val direct: DirectToEdge? = null,
    val error: String? = null,
    val request: SearchRequest? = null,
    val search: SearchState? = null,
    val quality: PhotoQuality? = null,
) {
    /** When somebody recognized the artwork, a bad photo does not matter. */
    val qualityProblem: PhotoQuality.Problem?
        get() {
            val recognized = when (search) {
                null -> report?.recognized != null
                is SearchState.Answered -> search.answer.outcome is SearchAnswer.Recognized
                else -> false
            }
            return quality?.problem.takeIf { !recognized }
        }

    /**
     * Last resort: neither the edges nor the cloud searched, and the phone has a proposal that it cannot confirm.
     */
    val unconfirmed: ArtworkName?
        get() = report?.proposal?.takeIf {
            search is SearchState.Failed && search.failure?.nobodySearched == true && request?.mode == CaptureMode.ON_SITE && it !in request.excluded
        }

    /** The artwork that the user sees as the answer or as the proposal. */
    val shownArtwork: ArtworkName?
        get() = when (search) {
            null -> report?.recognized
            is SearchState.Answered -> search.answer.outcome.artwork?.let { ArtworkName(it.artworkId, it.name) }
            else -> unconfirmed
        }

    /** The same artwork, with its card. Null when nothing must be in the history. */
    fun toHistoryNote(): HistoryNote? {
        if (request == null) return null
        if (search is SearchState.Answered) {
            val outcome = search.answer.outcome
            val card = outcome.artwork ?: return null
            val confirmed = outcome is SearchAnswer.Recognized
            return HistoryNote(request.requestId, card, confirmed, search.answer.resolvedBy, request.area, search.answer.mock)
        }
        if (shownArtwork == null) return null
        val card = report?.bestCard ?: return null
        return HistoryNote(request.requestId, card, confirmed = search == null, "mobile", request.area, report.mock)
    }
}

data class RecognitionTestUiState(
    /** False until the model and the saved catalogue are in memory. */
    val ready: Boolean = false,
    val downloading: Boolean = false,
    val analyzing: Boolean = false,
    val catalog: LocalCatalog? = null,
    /** Edges for the last position, null until the first download. */
    val nodes: NodeChoice? = null,
    /** False when [nodes] comes from the saved list, because the cloud did not answer. */
    val cloudAnswered: Boolean = true,
    /** Address written by the user, null when only the nodes of the cloud are used. */
    val manualEdge: HttpUrl? = null,
    /** Not null when an invented position replaces the real one. */
    val testPlace: TestPlace? = null,
    val position: PositionStatus = PositionStatus.Searching,
    val compass: CompassStatus = CompassStatus.Waiting,
    /** The direction that would be sent with a photo, null without a position. */
    val heading: Heading? = null,
    /** Names, directions and distances of the saved artworks around the current position, the ones in front of the camera first, null when the position is not usable. */
    val nearby: List<String>? = null,
    val results: List<PhotoResult> = emptyList(),
    val error: String? = null,
) {
    /** False while the catalogue is downloading: only one download at a time, and always from the chosen edge. */
    val canChangeCatalog: Boolean get() = ready && !downloading && !analyzing

    /** Also while the catalogue is downloading: with the edges off the app tries again every minute. The photo uses the saved one. */
    val canTakePhotos: Boolean get() = ready && !analyzing
}

class RecognitionTestViewModel(application: Application) : AndroidViewModel(application) {
    private val database = Room.databaseBuilder(application, CatalogDatabase::class.java, "catalog.db")
        // Only copies: after a change of the tables they are downloaded again.
        .fallbackToDestructiveMigration(dropAllTables = true)
        .build()
    private val client = OkHttpClient()
    private val token: suspend (Boolean) -> String? = { refresh -> accounts.token(refresh) ?: throw ApiException.NoToken() }
    private val cloud = CloudApi(BuildConfig.CLOUD_URL.toHttpUrl(), client, token = token)
    private val directory = NodeDirectory(cloud, database.nodes(), ::now)
    private val photoSearch = PhotoSearch(cloud, ::edge, ::nodeFailed)
    private val history = appHistory(application)
    private val repository = CatalogRepository(database.catalog(), ::edge)
    private var embedder: ImageEmbedder? = null
    private val source = GoogleLocationSource(application)
    private val tracker = PositionTracker(source, now = ::now)
    private val compass = CompassTracker(AndroidCompassSource(application), ::now)
    private val settings = application.getSharedPreferences("test_screen", Context.MODE_PRIVATE)
    private var following: Job? = null

    /** They read a photo again when it must be sent, so that only the last ones shot by the app stay in memory. */
    private var photos: List<suspend () -> ByteArray> = emptyList()
    private val searches = mutableMapOf<Int, Job>()
    private var analysis: Job? = null

    /** Only in memory: the position of the user is never saved. */
    private var downloadedFrom: PointDto? = null
    private var nextAutomaticDownload = Duration.ZERO
    private val _state = MutableStateFlow(RecognitionTestUiState(testPlace = savedTestPlace(), manualEdge = savedEdge()))
    val state: StateFlow<RecognitionTestUiState> = _state.asStateFlow()

    /** Null for a moment while the user is signing out. */
    val user: StateFlow<User?> = accounts.user

    init {
        directory.manual = _state.value.manualEdge?.let(::manualNode)
        viewModelScope.launch {
            // This object outlives the login screen: the next user must not see the photos of the previous one.
            accounts.user.map { it?.id }.distinctUntilChanged().drop(1).collect { forgetPhotos() }
        }
        viewModelScope.launch {
            try {
                withContext(Dispatchers.Default) {
                    if (!OpenCVLoader.initLocal()) throw IOException("OpenCV non si è caricato")
                    embedder = ImageEmbedder(readModel())
                }
                val saved = repository.saved()
                _state.update { it.copy(ready = true, catalog = saved) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Cannot prepare the recognition", e)
                _state.update { it.copy(error = e.message ?: "Errore nel caricamento") }
            }
        }
    }

    fun signOut() = accounts.signOut()

    private fun forgetPhotos() {
        analysis?.cancel()
        searches.values.forEach { it.cancel() }
        searches.clear()
        photos = emptyList()
        nextAutomaticDownload = Duration.ZERO
        _state.update { it.copy(analyzing = false, results = emptyList(), error = null) }
    }

    /** While the screen is visible. Call it again after a change of the permission. */
    fun startFollowing() {
        sendHistory()
        following?.cancel()
        following = viewModelScope.launch {
            launch { tracker.run() }
            launch { compass.run() }
            while (isActive) {
                updatePosition()
                delay(1.seconds)
            }
        }
    }

    fun stopFollowing() {
        following?.cancel()
    }

    /** @param place null for the real position. */
    fun useTestPlace(place: TestPlace?) {
        settings.edit().putString(TEST_PLACE_KEY, place?.name).apply()
        downloadedFrom = null
        nextAutomaticDownload = Duration.ZERO
        _state.update { it.copy(testPlace = place, error = null) }
        updatePosition()
    }

    /** @return false when the address cannot be used: then nothing changes. */
    fun useEdge(address: String): Boolean {
        val url = parseEdgeAddress(address) ?: return false
        changeEdge(url)
        return true
    }

    /** Back to the nodes of the cloud only. */
    fun removeEdge() = changeEdge(null)

    private fun changeEdge(url: HttpUrl?) {
        settings.edit().putString(EDGE_KEY, url?.toString()).apply()
        directory.manual = url?.let(::manualNode)
        // The catalogue must come from the new edge.
        downloadedFrom = null
        nextAutomaticDownload = Duration.ZERO
        _state.update { it.copy(manualEdge = url, nodes = null, error = null) }
        updatePosition()
    }

    private fun savedEdge(): HttpUrl? = settings.getString(EDGE_KEY, null)?.let(::parseEdgeAddress)

    private fun savedTestPlace(): TestPlace? =
        settings.getString(TEST_PLACE_KEY, null)?.let { name -> TestPlace.entries.find { it.name == name } }

    /** The catalogue follows the user, or the chosen test place. */
    private fun updatePosition() {
        val compassStatus = compass.status()
        _state.update { it.copy(position = tracker.status(), compass = compassStatus) }
        val area = currentArea()
        val heading = headingIn(area, (compassStatus as? CompassStatus.Ready)?.direction)
        _state.update {
            it.copy(
                heading = heading,
                nearby = area?.let { a -> it.catalog?.within(a)?.cards?.towards(a.center, heading)?.map { card -> card.nearbyLabel(a.center) } },
            )
        }
        if (area == null || !needsNewCatalog(downloadedFrom, area.center)) return
        if (now() >= nextAutomaticDownload) download(area)
    }

    /** The direction is real also with an invented position, so that the compass can be tried and shown indoors. */
    private fun headingIn(area: SearchArea?, direction: CameraDirection?): Heading? =
        if (area == null) null else direction?.toHeading(magneticDeclinationDeg(area.center, Instant.now()))

    /** To be read when the user takes the photo. */
    fun cameraDirection(): CameraDirection? = compass.direction()

    private fun currentArea(): SearchArea? =
        _state.value.testPlace?.area ?: (tracker.status() as? PositionStatus.Ready)?.area

    fun refreshCatalog() {
        val area = currentArea()
        if (area == null) {
            _state.update { it.copy(error = "serve la posizione per scaricare le opere vicine") }
        } else {
            download(area, newNodes = true)
        }
    }

    /** @param newNodes true to ask the cloud for the nodes also when the last list is recent. */
    private fun download(area: SearchArea, newNodes: Boolean = false) {
        if (!_state.value.ready || _state.value.downloading || _state.value.analyzing) return
        _state.update { it.copy(downloading = true, error = null) }
        viewModelScope.launch {
            try {
                val nodes = findNodes(area, newNodes)
                val catalog = repository.refresh(nodes, area.center, ceil(area.radiusM).toInt(), ::nodeFailed)
                downloadedFrom = area.center
                Log.i(
                    TAG,
                    "catalog node=${catalog.nodeId} version=${catalog.catalogVersion} artworks=${catalog.cards.size} " +
                        "total_in_radius=${catalog.totalInRadius} " +
                        "simulated_position=${area.simulated}",
                )
                _state.update { it.copy(catalog = catalog) }
            } catch (e: ApiException) {
                Log.w(TAG, "catalog failed: ${e.message}")
                nextAutomaticDownload = now() + RETRY_AFTER
                _state.update { it.copy(error = e.text()) }
            } finally {
                _state.update { it.copy(downloading = false) }
            }
        }
    }

    /** When the cloud does not answer, the saved list is good enough: the edges rarely change. */
    private suspend fun findNodes(area: SearchArea, force: Boolean): List<EdgeNode> {
        val cloudAnswered = try {
            directory.update(area.center, force)
            true
        } catch (e: ApiException) {
            Log.w(TAG, "nodes failed, using the saved ones: ${e.message}")
            false
        }
        val choice = directory.around(area.center)
        Log.i(TAG, "nodes=${choice.nodes.map { it.nodeId }} covering=${choice.covering} from_cloud=$cloudAnswered")
        _state.update { it.copy(nodes = choice, cloudAnswered = cloudAnswered) }
        return choice.nodes
    }

    private fun nodeFailed(node: EdgeNode, problem: ApiException) {
        Log.w(TAG, "node=${node.nodeId} failed: ${problem.message}")
        if (problem is ApiException.Unreachable) directory.unreachable(node)
    }

    private fun edge(node: EdgeNode) = EdgeApi(node.url, client, token = token)

    /**
     * Nobody knows where a gallery photo was taken, so it goes to the edge. With the test position it is compared
     * as if it were taken there, to try the recognition without walking around Rome.
     */
    fun analyzeGallery(photos: List<Uri>) {
        val direct = if (_state.value.testPlace != null) null else DirectToEdge.GALLERY
        analyze(photos.map { uri -> suspend { read(uri) } }, direct, pointed = null, canRetake = false)
    }

    /** The photo is never saved: it stays in memory until the next one, because the user can search again. */
    fun analyzeShot(shot: Shot) {
        val direct = if (shot.mode == CaptureMode.IMAGE_ONLY) DirectToEdge.PICTURE else null
        analyze(listOf(suspend { shot.photo }), direct, shot.direction, canRetake = true)
    }

    /**
     * @param pointed direction of the camera at the shot, null for the gallery.
     * @param canRetake true to ask the user before sending a bad photo.
     */
    private fun analyze(photos: List<suspend () -> ByteArray>, direct: DirectToEdge?, pointed: CameraDirection?, canRetake: Boolean) {
        val recognizer = PhotoRecognizer(embedder ?: return)
        if (photos.isEmpty() || _state.value.analyzing) return
        // The answers for the old photos are not needed any more.
        searches.values.forEach { it.cancel() }
        searches.clear()
        this.photos = photos
        _state.update { it.copy(analyzing = true, results = emptyList()) }
        analysis = viewModelScope.launch {
            val capturedAt = Instant.now()
            val area = if (direct != null) null else _state.value.testPlace?.area ?: tracker.areaForShot()
            val heading = headingIn(area, pointed)
            // One at a time, so that the measured times are not affected by the other photos.
            photos.forEachIndexed { index, photo ->
                val result = analyzeOne(index + 1, photo, recognizer, area, heading, direct, capturedAt)
                _state.update { it.copy(results = it.results + result) }
                if (result.shownArtwork != null) updateHistory(result.number)
            }
            _state.update { it.copy(analyzing = false) }
            // After all the local results, not to slow them down.
            _state.value.results.forEach { result ->
                when {
                    result.request == null || result.report?.recognized != null -> Unit
                    canRetake && result.qualityProblem != null -> change(result.number) { it.copy(search = SearchState.Paused) }
                    else -> search(result.number, result.request)
                }
            }
        }
    }

    /** Also to send a photo that is not good. Same question and same `request_id`. If the cloud already has the photo, it is only asked for the outcome. */
    fun retry(number: Int) {
        val result = result(number) ?: return
        val request = result.request ?: return
        when (val search = result.search) {
            is SearchState.Failed -> search(number, request, resumed = search.failure?.takeIf { it.cloudHasPhoto })
            SearchState.Cancelled, SearchState.Paused -> search(number, request)
            else -> Unit
        }
    }

    fun cancelSearch(number: Int) {
        if (result(number)?.search !is SearchState.Running) return
        searches.remove(number)?.cancel()
        change(number) { it.copy(search = SearchState.Cancelled) }
    }

    /** Also when the phone recognized it. After the first tap nothing is shown, so a second one does nothing. */
    fun refuseArtwork(number: Int) {
        val result = result(number) ?: return
        val request = result.request ?: return
        val refused = result.shownArtwork ?: return
        forgetInHistory(request.requestId)
        search(number, request.without(refused))
    }

    /** The user forgot to turn "Dal vivo" off. */
    fun declarePicture(number: Int) {
        val request = result(number)?.request ?: return
        if (request.mode != CaptureMode.ON_SITE) return
        forgetInHistory(request.requestId)
        search(number, request.asPicture())
    }

    /** The history has what the screen shows for this photo: a better answer replaces the proposal, no artwork removes it. */
    private suspend fun updateHistory(number: Int) {
        val userId = user.value?.id ?: return
        val result = result(number) ?: return
        val requestId = result.request?.requestId ?: return
        // A new photo closes the old searches, but what they found must not be lost.
        withContext(NonCancellable) {
            val note = result.toHistoryNote()
            if (note != null) history.save(userId, note) else history.remove(userId, requestId)
        }
        sendHistory()
    }

    /** The answer was wrong, and the new search has another `request_id`. */
    private fun forgetInHistory(requestId: String) {
        val userId = user.value?.id ?: return
        viewModelScope.launch {
            history.remove(userId, requestId)
            sendHistory()
        }
    }

    /** What is not sent now stays on the phone until the next time. */
    private fun sendHistory() {
        val userId = user.value?.id ?: return
        viewModelScope.launch {
            try {
                history.send(userId)
            } catch (e: ApiException) {
                Log.w(TAG, "history not sent: ${e.message}")
            }
        }
    }

    private fun result(number: Int): PhotoResult? = _state.value.results.find { it.number == number }

    private fun change(number: Int, change: (PhotoResult) -> PhotoResult) = _state.update { state ->
        state.copy(results = state.results.map { if (it.number == number) change(it) else it })
    }

    private fun search(number: Int, request: SearchRequest, resumed: SearchFailure? = null) {
        val photo = photos.getOrNull(number - 1) ?: return
        searches.remove(number)?.cancel()
        change(number) { it.copy(request = request, search = SearchState.Running(resumed?.step ?: SearchStep.EDGE)) }
        searches[number] = viewModelScope.launch {
            val outcome = try {
                ask(number, photo, request, resumed)
            } catch (e: SearchFailure) {
                Log.w(TAG, "search photo=$number request_id=${request.requestId} failed at ${e.message}")
                SearchState.Failed(e.text(), canRetry = e.problem !is ApiException.Refused, e)
            } catch (e: IOException) {
                Log.e(TAG, "search photo=$number request_id=${request.requestId} cannot prepare the photo", e)
                SearchState.Failed("la foto non è leggibile", canRetry = false, failure = null)
            }
            change(number) { it.copy(search = outcome) }
            updateHistory(number)
        }
    }

    private suspend fun ask(number: Int, photo: suspend () -> ByteArray, request: SearchRequest, resumed: SearchFailure?): SearchState {
        val start = now()
        val onStep = { step: SearchStep -> change(number) { it.copy(search = SearchState.Running(step)) } }
        var uploadBytes = 0
        val answer = if (resumed != null) {
            photoSearch.resume(resumed, request, onStep)
        } else {
            photoSearch.search(nodesFor(request), request, onStep) {
                val original = photo()
                withContext(Dispatchers.Default) { uploadJpeg(original) }.also { uploadBytes = it.size }
            }
        }
        val time = now() - start
        Log.i(
            TAG,
            "search photo=$number request_id=${request.requestId} mode=${request.mode.contractName} " +
                "simulated_position=${request.area?.simulated ?: false} excluded=${request.excluded.size} " +
                "upload_bytes=$uploadBytes outcome=${answer.outcome::class.simpleName?.lowercase()} " +
                "artwork=${answer.outcome.artwork?.artworkId} resolved_by=${answer.resolvedBy} mock=${answer.mock} " +
                "total_ms=${time.inWholeMilliseconds}",
        )
        return SearchState.Answered(answer, time)
    }

    /** Empty when only the cloud is left. */
    private suspend fun nodesFor(request: SearchRequest): List<EdgeNode> =
        if (request.area != null) {
            directory.around(request.area.center).nodes.ifEmpty { findNodes(request.area, force = false) }
        } else {
            directory.withoutPosition(lastUsed = _state.value.catalog?.nodeId)
        }

    private fun now(): Duration = SystemClock.elapsedRealtimeNanos().nanoseconds

    private suspend fun read(uri: Uri): ByteArray = withContext(Dispatchers.IO) {
        getApplication<Application>().contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IOException("Foto non leggibile")
    }

    private suspend fun analyzeOne(
        number: Int,
        photo: suspend () -> ByteArray,
        recognizer: PhotoRecognizer,
        area: SearchArea?,
        heading: Heading?,
        direct: DirectToEdge?,
        capturedAt: Instant,
    ): PhotoResult = try {
        val bytes = photo()
        withContext(Dispatchers.Default) {
            val nearby = area?.let { _state.value.catalog?.within(it) }
            val reason = when {
                direct != null -> direct
                area == null -> DirectToEdge.NO_POSITION
                nearby == null || nearby.cards.isEmpty() -> DirectToEdge.NOTHING_NEARBY
                !nearby.isComparable -> DirectToEdge.OTHER_MODEL
                else -> null
            }
            val simulated = area?.simulated ?: false
            val opened = measureTimedValue { decodeReduced(bytes) }
            val quality = quality(number, opened.value)
            val report = if (reason == null) recognizer.recognize(opened.value, opened.duration, nearby!!) else null
            log(number, if (area == null) CaptureMode.IMAGE_ONLY else CaptureMode.ON_SITE, simulated, heading, report, reason)
            // The most similar ones first, then the ones that the phone could not compare.
            val ordered = if (area == null) emptyList() else nearby?.cards.orEmpty().towards(area.center, heading)
            val candidates = report?.ranking.orEmpty().map { it.artworkId } + ordered.map { it.artworkId }
            val request = SearchRequest(capturedAt, area, candidates.distinct(), heading = heading)
            PhotoResult(number, thumbnail(bytes), simulated, report, reason, request = request, quality = quality)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e(TAG, "photo=$number failed", e)
        PhotoResult(number, null, error = e.message ?: "Foto non leggibile")
    }

    /** Without it the photo is treated as a good one. */
    private fun quality(number: Int, photo: Bitmap): PhotoQuality? = try {
        val quality = measureTimedValue { measureQuality(photo) }
        val (sharpness, light) = quality.value
        Log.i(
            TAG,
            "photo=$number sharpness=${sharpness?.let { "%.3f".format(Locale.ROOT, it) }} light=$light " +
                "problem=${quality.value.problem?.name?.lowercase()} quality_ms=${quality.duration.inWholeMilliseconds}",
        )
        quality.value
    } catch (e: CvException) {
        Log.w(TAG, "photo=$number quality not measured", e)
        null
    }

    private fun thumbnail(bytes: ByteArray): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
            val size: Size = info.size
            val scale = max(1, max(size.width, size.height) / THUMBNAIL_PX)
            decoder.setTargetSampleSize(scale)
        }

    /** Results only: never the photo or its location. */
    private fun log(number: Int, mode: CaptureMode, simulated: Boolean, heading: Heading?, report: PhotoReport?, direct: DirectToEdge?) {
        val start = "photo=$number mode=${mode.contractName} simulated_position=$simulated " +
            "heading=${heading?.degrees} heading_error=${heading?.accuracyDeg?.roundToInt()}"
        if (report == null) {
            Log.i(TAG, "$start outcome=[direct_to_edge ${direct?.name?.lowercase()}]")
            return
        }
        val outcome = when (val decision = report.decision) {
            is LocalDecision.Recognized -> "recognized ${decision.artworkId}"
            is LocalDecision.AskEdge -> "ask_edge ${decision.reason.name.lowercase()}"
        }
        val top = report.ranking.take(3).joinToString { "${it.name}=${"%.3f".format(Locale.ROOT, it.similarity)}" }
        Log.i(
            TAG,
            "$start candidates=${report.ranking.size} outcome=[$outcome] top_similarity=[$top] " +
                "open_ms=${report.openTime.inWholeMilliseconds} embed_ms=${report.embedTime.inWholeMilliseconds} " +
                "compare_us=${report.compareTime.inWholeMicroseconds}",
        )
    }

    private fun readModel(): ByteArray = try {
        getApplication<Application>().assets.open(ImageEmbedder.MODEL_ASSET).use { it.readBytes() }
    } catch (e: FileNotFoundException) {
        throw IOException("manca il modello, vedi mobile/README.md", e)
    }

    /** For the catalogue. */
    private fun ApiException.text(): String = when (this) {
        is ApiException.Unreachable -> "l'edge non risponde"
        is ApiException.TooSlow -> "l'edge ci mette troppo"
        is ApiException.NoToken -> "serve Internet per confermare il tuo accesso"
        is ApiException.Unauthorized -> "l'edge non accetta il tuo accesso"
        is ApiException.Unavailable -> "l'edge è occupato, riprova tra poco"
        is ApiException.NoNode -> "non conosco nessun edge da usare"
        is ApiException.Refused -> "l'edge non accetta la richiesta"
        is ApiException.CloudUnreachable, is ApiException.StillSearching, is ApiException.NotFound, is ApiException.InvalidAnswer ->
            "la risposta dell'edge non è valida"
    }

    private fun SearchFailure.text(): String {
        // The edges stop the search only for the user or for the photo.
        if (step == SearchStep.EDGE) return if (problem is ApiException.Refused) "l'edge non accetta questa foto" else problem.text()
        val cloud = when (problem) {
            is ApiException.Unreachable, is ApiException.TooSlow -> "il cloud non risponde"
            is ApiException.StillSearching -> "il cloud sta ancora cercando, riprova tra poco"
            is ApiException.Unavailable -> if (problem.busy) "il cloud è occupato, riprova tra poco" else "il cloud ha un problema, riprova tra poco"
            is ApiException.NotFound -> "il cloud non ha ricevuto la foto"
            is ApiException.Unauthorized -> "il cloud non accetta il tuo accesso"
            is ApiException.NoToken -> "serve Internet per confermare il tuo accesso"
            is ApiException.Refused -> "il cloud non accetta questa foto"
            is ApiException.NoNode, is ApiException.CloudUnreachable, is ApiException.InvalidAnswer -> "la risposta del cloud non è valida"
        }
        return if (edgeSearched) "l'edge non conosce l'opera e $cloud" else "nessun edge ha risposto e $cloud"
    }

    override fun onCleared() {
        embedder?.close()
        database.close()
    }

    private companion object {
        const val TAG = "RecognitionTest"
        const val THUMBNAIL_PX = 400

        const val TEST_PLACE_KEY = "test_place"
        const val EDGE_KEY = "manual_edge"

        /** After a failed automatic download. The button works at any time. */
        val RETRY_AFTER = 60.seconds
    }
}
