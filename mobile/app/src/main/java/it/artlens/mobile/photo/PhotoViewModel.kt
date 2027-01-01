package it.artlens.mobile.photo

import android.app.Application
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import it.artlens.mobile.BuildConfig
import it.artlens.mobile.auth.User
import it.artlens.mobile.auth.accounts
import it.artlens.mobile.camera.Shot
import it.artlens.mobile.history.appHistory
import it.artlens.mobile.location.CameraDirection
import it.artlens.mobile.measure.Measures
import it.artlens.mobile.nearby.NearbyCatalog
import it.artlens.mobile.network.ApiException
import it.artlens.mobile.nodes.CloudApi
import it.artlens.mobile.recognition.CaptureMode
import it.artlens.mobile.recognition.ImageEmbedder
import it.artlens.mobile.search.PhotoSearch
import it.artlens.mobile.search.SearchFailure
import it.artlens.mobile.search.SearchRequest
import it.artlens.mobile.search.SearchStep
import java.io.FileNotFoundException
import java.io.IOException
import java.time.Instant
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

    /** The photos of a dataset instead of the ones of the user. Nothing else works in the meantime, not to change the measured times. */
    val measures = Measures(application, viewModelScope, client, token, { embedder?.let(::PhotoRecognizer) }, nearby::nodesFor, { user.value?.id })
    private val pipeline = PhotoPipeline(PhotoSearch(cloud, nearby::edge, nearby::nodeFailed))
    private val history = appHistory(application)
    private var embedder: ImageEmbedder? = null

    /** They read a photo again when it must be sent, so that only the last ones shot by the app stay in memory. */
    private var photos: List<suspend () -> ByteArray> = emptyList()
    private val searches = mutableMapOf<Int, Job>()
    private var analysis: Job? = null
    private var visible = false

    /** Null for a moment while the user is signing out. */
    val user: StateFlow<User?> = accounts.user

    init {
        viewModelScope.launch {
            // This object outlives the login screen: the next user must not see the photos of the previous one.
            accounts.user.map { it?.id }.distinctUntilChanged().drop(1).collect { forgetPhotos() }
        }
        viewModelScope.launch {
            measures.state.map { it.running != null }.distinctUntilChanged().drop(1).collect { follow() }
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
        measures.stop()
        searches.values.forEach { it.cancel() }
        searches.clear()
        photos = emptyList()
        nearby.userChanged()
        _state.update { it.copy(analyzing = false, results = emptyList()) }
    }

    /** While the app is visible. Call it again after a change of the permission. */
    fun startFollowing() {
        visible = true
        sendHistory()
        follow()
    }

    /** @param turning true when the phone is only being rotated: the app is back at once. */
    fun stopFollowing(turning: Boolean) {
        visible = false
        nearby.stopFollowing()
        if (!turning) measures.stop()
    }

    /** Position, compass and downloads stop during a measure. */
    private fun follow() {
        if (visible && measures.state.value.running == null) nearby.startFollowing() else nearby.stopFollowing()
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
                val result = pipeline.compare(index + 1, photo, recognizer, nearby.state.value.catalog, area, heading, direct, capturedAt)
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
                pipeline.ask(number, photo, request, { nearby.nodesFor(request.area) }, resumed) { step ->
                    change(number) { it.copy(search = SearchState.Running(step)) }
                }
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

    private suspend fun read(uri: Uri): ByteArray = withContext(Dispatchers.IO) {
        getApplication<Application>().contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IOException("The gallery did not open the photo")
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
    }
}
