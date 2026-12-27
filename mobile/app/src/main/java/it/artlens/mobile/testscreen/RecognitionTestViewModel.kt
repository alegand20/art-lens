package it.artlens.mobile.testscreen

import android.app.Application
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.Log
import android.util.Size
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import it.artlens.mobile.catalog.CatalogDatabase
import it.artlens.mobile.catalog.CatalogRepository
import it.artlens.mobile.catalog.EdgeApi
import it.artlens.mobile.catalog.EdgeException
import it.artlens.mobile.catalog.LocalCatalog
import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.recognition.ImageEmbedder
import it.artlens.mobile.recognition.LocalDecision
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.opencv.android.OpenCVLoader
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.ByteBuffer
import java.util.Locale
import kotlin.math.max

data class PhotoResult(val number: Int, val thumbnail: Bitmap?, val report: PhotoReport?, val error: String?)

data class RecognitionTestUiState(
    /** False until the model and the saved catalogue are in memory. */
    val ready: Boolean = false,
    val downloading: Boolean = false,
    val analyzing: Boolean = false,
    val catalog: LocalCatalog? = null,
    val results: List<PhotoResult> = emptyList(),
    val error: String? = null,
)

class RecognitionTestViewModel(application: Application) : AndroidViewModel(application) {
    private val database = Room.databaseBuilder(application, CatalogDatabase::class.java, "catalog.db").build()
    private val repository = CatalogRepository(EdgeApi(TEST_EDGE_URL.toHttpUrl()), database.catalog())
    private var embedder: ImageEmbedder? = null
    private val _state = MutableStateFlow(RecognitionTestUiState())
    val state: StateFlow<RecognitionTestUiState> = _state.asStateFlow()

    init {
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

    fun refreshCatalog() {
        if (!_state.value.ready || _state.value.downloading || _state.value.analyzing) return
        _state.update { it.copy(downloading = true, error = null) }
        viewModelScope.launch {
            try {
                val catalog = repository.refresh(TEST_POSITION, TEST_RADIUS_M)
                Log.i(TAG, "catalog node=${catalog.nodeId} version=${catalog.catalogVersion} artworks=${catalog.cards.size}")
                _state.update { it.copy(catalog = catalog, results = emptyList()) }
            } catch (e: EdgeException) {
                Log.w(TAG, "catalog failed: ${e.message}")
                _state.update { it.copy(error = e.text()) }
            } finally {
                _state.update { it.copy(downloading = false) }
            }
        }
    }

    fun analyzeGallery(photos: List<Uri>) = analyze(photos.map { uri -> suspend { read(uri) } })

    /** The photo stays in memory only until the end of the analysis: then just the thumbnail is left. */
    fun analyzeShot(photo: ByteArray) = analyze(listOf(suspend { photo }))

    private fun analyze(photos: List<suspend () -> ByteArray>) {
        val recognizer = PhotoRecognizer(embedder ?: return)
        val catalog = _state.value.catalog ?: return
        if (photos.isEmpty() || _state.value.analyzing) return
        _state.update { it.copy(analyzing = true, results = emptyList()) }
        viewModelScope.launch {
            // One at a time, so that the measured times are not affected by the other photos.
            photos.forEachIndexed { index, photo ->
                val result = analyzeOne(index + 1, photo, recognizer, catalog)
                _state.update { it.copy(results = it.results + result) }
            }
            _state.update { it.copy(analyzing = false) }
        }
    }

    private suspend fun read(uri: Uri): ByteArray = withContext(Dispatchers.IO) {
        getApplication<Application>().contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IOException("Foto non leggibile")
    }

    private suspend fun analyzeOne(
        number: Int,
        photo: suspend () -> ByteArray,
        recognizer: PhotoRecognizer,
        catalog: LocalCatalog,
    ): PhotoResult = try {
        val bytes = photo()
        withContext(Dispatchers.Default) {
            val report = recognizer.recognize(bytes, catalog)
            log(number, report)
            PhotoResult(number, thumbnail(bytes), report, null)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e(TAG, "photo=$number failed", e)
        PhotoResult(number, null, null, e.message ?: "Foto non leggibile")
    }

    private fun thumbnail(bytes: ByteArray): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
            val size: Size = info.size
            val scale = max(1, max(size.width, size.height) / THUMBNAIL_PX)
            decoder.setTargetSampleSize(scale)
        }

    /** Results only: never the photo or its location. */
    private fun log(number: Int, report: PhotoReport) {
        val outcome = when (val decision = report.decision) {
            is LocalDecision.Recognized -> "recognized ${decision.artworkId}"
            is LocalDecision.AskEdge -> "ask_edge ${decision.reason.name.lowercase()}"
        }
        val top = report.ranking.take(3).joinToString { "${it.name}=${"%.3f".format(Locale.ROOT, it.similarity)}" }
        Log.i(
            TAG,
            "photo=$number outcome=[$outcome] top_similarity=[$top] open_ms=${report.openTime.inWholeMilliseconds} " +
                "embed_ms=${report.embedTime.inWholeMilliseconds} compare_us=${report.compareTime.inWholeMicroseconds}",
        )
    }

    private fun readModel(): ByteArray = try {
        getApplication<Application>().assets.open(ImageEmbedder.MODEL_ASSET).use { it.readBytes() }
    } catch (e: FileNotFoundException) {
        throw IOException("manca il modello, vedi mobile/README.md", e)
    }

    private fun EdgeException.text(): String = when (this) {
        is EdgeException.Unreachable -> "l'edge non risponde"
        is EdgeException.Unauthorized -> "l'edge non accetta l'accesso"
        is EdgeException.Unavailable -> "l'edge è occupato, riprova tra poco"
        is EdgeException.InvalidAnswer -> "la risposta dell'edge non è valida"
    }

    override fun onCleared() {
        embedder?.close()
        database.close()
    }

    private companion object {
        const val TAG = "RecognitionTest"
        const val THUMBNAIL_PX = 400

        /** The mock edge on the computer, see README. The app will get the address from `GET /v1/nodes`. */
        const val TEST_EDGE_URL = "http://localhost:8000"

        /** TEST ONLY: until the app reads the GPS, a fixed point in Rome and a radius with all the test artworks. */
        val TEST_POSITION = PointDto(lat = 41.8967, lon = 12.4822)
        const val TEST_RADIUS_M = 10_000
    }
}
