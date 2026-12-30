package it.artlens.mobile.photo

import android.app.Application
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import android.util.Size
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import it.artlens.mobile.BuildConfig
import it.artlens.mobile.auth.User
import it.artlens.mobile.auth.accounts
import it.artlens.mobile.camera.Shot
import it.artlens.mobile.history.appHistory
import it.artlens.mobile.itinerary.ItineraryBrowser
import it.artlens.mobile.itinerary.ItineraryFinder
import it.artlens.mobile.location.CameraDirection
import it.artlens.mobile.location.Heading
import it.artlens.mobile.location.SearchArea
import it.artlens.mobile.location.towards
import it.artlens.mobile.location.within
import it.artlens.mobile.nearby.NearbyCatalog
import it.artlens.mobile.network.ApiException
import it.artlens.mobile.nodes.CloudApi
import it.artlens.mobile.recognition.CaptureMode
import it.artlens.mobile.recognition.ImageEmbedder
import it.artlens.mobile.recognition.LocalDecision
import it.artlens.mobile.recognition.PhotoQuality
import it.artlens.mobile.recognition.decodeReduced
import it.artlens.mobile.recognition.measureQuality
import it.artlens.mobile.search.PhotoSearch
import it.artlens.mobile.search.SearchFailure
import it.artlens.mobile.search.SearchRequest
import it.artlens.mobile.search.SearchStep
import it.artlens.mobile.search.uploadJpeg
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.ByteBuffer
import java.time.Instant
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.measureTimedValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.opencv.android.OpenCVLoader
import org.opencv.core.CvException

data class PhotoUiState(
    /** False until the model is in memory. */
    val ready: Boolean = false,
    /** True when the model cannot be loaded: this copy of the app is not complete. */
    val broken: Boolean = false,
    val analyzing: Boolean = false,
    val results: List<PhotoResult> = emptyList(),
) {
    /** Also while the catalogue is downloading: with the edges off the app tries again every minute. The photo uses the saved one. */
    val canTakePhotos: Boolean get() = ready && !analyzing
}

/** The photos of the user: comparison on the phone, then search on the edges and on the cloud. */
class PhotoViewModel(application: Application) : AndroidViewModel(application) {
    private val client = OkHttpClient()
    private val token: suspend (Boolean) -> String? = { refresh -> accounts.token(refresh) ?: throw ApiException.NoToken() }
    private val cloud = CloudApi(BuildConfig.CLOUD_URL.toHttpUrl(), client, token = token)
    private val _state = MutableStateFlow(PhotoUiState())
    val state: StateFlow<PhotoUiState> = _state.asStateFlow()

    /** Position and artworks around the user. No download during an analysis, not to change the measured times. */
    val nearby = NearbyCatalog(application, viewModelScope, cloud, client, token, canDownload = { !_state.value.analyzing })
    private val photoSearch = PhotoSearch(cloud, nearby::edge, nearby::nodeFailed)
    val itineraries = ItineraryBrowser(
        viewModelScope,
        ItineraryFinder(cloud, nearby::edge, nearby::nodeFailed),
        position = { nearby.state.value.area?.center },
        nodes = { nearby.nodesFor(nearby.state.value.area) },
        log = { Log.i("Itineraries", it) },
    )
    private val history = appHistory(application)
    private var embedder: ImageEmbedder? = null

    /** They read a photo again when it must be sent, so that only the last ones shot by the app stay in memory. */
    private var photos: List<suspend () -> ByteArray> = emptyList()
    private val searches = mutableMapOf<Int, Job>()
    private var analysis: Job? = null

    /** Null for a moment while the user is signing out. */
    val user: StateFlow<User?> = accounts.user

    init {
        viewModelScope.launch {
            // This object outlives the login screen: the next user must not see the photos of the previous one.
            accounts.user.map { it?.id }.distinctUntilChanged().drop(1).collect { forgetPhotos() }
        }
        viewModelScope.launch {
            try {
                withContext(Dispatchers.Default) {
                    if (!OpenCVLoader.initLocal()) throw IOException("OpenCV was not loaded")
                    embedder = ImageEmbedder(readModel())
                }
                _state.update { it.copy(ready = true) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Cannot prepare the recognition", e)
                _state.update { it.copy(broken = true) }
            }
        }
    }

    fun signOut() = accounts.signOut()

    private fun forgetPhotos() {
        analysis?.cancel()
        searches.values.forEach { it.cancel() }
        searches.clear()
        photos = emptyList()
        nearby.userChanged()
        itineraries.forget()
        _state.update { it.copy(analyzing = false, results = emptyList()) }
    }

    /** While the app is visible. Call it again after a change of the permission. */
    fun startFollowing() {
        sendHistory()
        nearby.startFollowing()
    }

    /**
     * Nobody knows where a gallery photo was taken, so it goes to the edge. With the test position it is compared
     * as if it were taken there, to try the recognition without walking around Rome.
     */
    fun analyzeGallery(photos: List<Uri>) {
        val direct = if (nearby.state.value.testPlace != null) null else DirectToEdge.GALLERY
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
            val area = if (direct != null) null else nearby.areaForShot()
            val heading = nearby.headingIn(area, pointed)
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
                SearchState.Failed(canRetry = e.problem !is ApiException.Refused, e)
            } catch (e: IOException) {
                Log.e(TAG, "search photo=$number request_id=${request.requestId} cannot prepare the photo", e)
                SearchState.Failed(canRetry = false, failure = null)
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
            photoSearch.search(nearby.nodesFor(request.area), request, onStep) {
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

    private fun now(): Duration = SystemClock.elapsedRealtimeNanos().nanoseconds

    private suspend fun read(uri: Uri): ByteArray = withContext(Dispatchers.IO) {
        getApplication<Application>().contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IOException("The gallery did not open the photo")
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
            val catalog = area?.let { nearby.state.value.catalog?.within(it) }
            val reason = when {
                direct != null -> direct
                area == null -> DirectToEdge.NO_POSITION
                catalog == null || catalog.cards.isEmpty() -> DirectToEdge.NOTHING_NEARBY
                !catalog.isComparable -> DirectToEdge.OTHER_MODEL
                else -> null
            }
            val simulated = area?.simulated ?: false
            val opened = measureTimedValue { decodeReduced(bytes) }
            val quality = quality(number, opened.value)
            val report = if (reason == null) recognizer.recognize(opened.value, opened.duration, catalog!!) else null
            log(number, if (area == null) CaptureMode.IMAGE_ONLY else CaptureMode.ON_SITE, simulated, heading, report, reason)
            // The most similar ones first, then the ones that the phone could not compare.
            val ordered = if (area == null) emptyList() else catalog?.cards.orEmpty().towards(area.center, heading)
            val candidates = report?.ranking.orEmpty().map { it.artworkId } + ordered.map { it.artworkId }
            val request = SearchRequest(capturedAt, area, candidates.distinct(), heading = heading)
            PhotoResult(number, thumbnail(bytes), simulated, report, reason, request = request, quality = quality)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e(TAG, "photo=$number failed", e)
        PhotoResult(number, null, unreadable = true)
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
        throw IOException("The model is missing, see mobile/README.md", e)
    }

    override fun onCleared() {
        embedder?.close()
        nearby.close()
    }

    private companion object {
        const val TAG = "RecognitionTest"
        /** Enough for the width of a phone. */
        const val THUMBNAIL_PX = 800
    }
}
