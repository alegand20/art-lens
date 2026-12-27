package it.artlens.mobile.testscreen

import android.app.Application
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.Log
import android.util.Size
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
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
import org.opencv.android.OpenCVLoader
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.ByteBuffer
import java.util.Locale
import kotlin.math.max

data class PhotoResult(val number: Int, val thumbnail: Bitmap?, val report: PhotoReport?, val error: String?)

data class RecognitionTestUiState(
    val loading: Boolean = true,
    val analyzing: Boolean = false,
    val catalog: List<ReferenceArtwork> = emptyList(),
    val results: List<PhotoResult> = emptyList(),
    val error: String? = null,
)

class RecognitionTestViewModel(application: Application) : AndroidViewModel(application) {
    private var embedder: ImageEmbedder? = null
    private var recognizer: PhotoRecognizer? = null
    private val _state = MutableStateFlow(RecognitionTestUiState())
    val state: StateFlow<RecognitionTestUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            try {
                val catalog = withContext(Dispatchers.Default) {
                    if (!OpenCVLoader.initLocal()) throw IOException("OpenCV non si è caricato")
                    val embedder = ImageEmbedder(readModel()).also { embedder = it }
                    ReferenceCatalog(application.assets, embedder).load().also {
                        recognizer = PhotoRecognizer(embedder, it)
                    }
                }
                _state.update { it.copy(loading = false, catalog = catalog) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Cannot prepare the recognition", e)
                _state.update { it.copy(loading = false, error = e.message ?: "Errore nel caricamento") }
            }
        }
    }

    fun analyze(photos: List<Uri>) {
        val recognizer = recognizer
        if (photos.isEmpty() || recognizer == null || _state.value.analyzing) return
        _state.update { it.copy(analyzing = true, results = emptyList()) }
        viewModelScope.launch {
            // One at a time, so that the measured times are not affected by the other photos.
            photos.forEachIndexed { index, uri ->
                val result = analyzeOne(index + 1, uri, recognizer)
                _state.update { it.copy(results = it.results + result) }
            }
            _state.update { it.copy(analyzing = false) }
        }
    }

    private suspend fun analyzeOne(number: Int, uri: Uri, recognizer: PhotoRecognizer): PhotoResult = try {
        val bytes = withContext(Dispatchers.IO) {
            getApplication<Application>().contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: throw IOException("Foto non leggibile")
        }
        withContext(Dispatchers.Default) {
            val report = recognizer.recognize(bytes)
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

    override fun onCleared() {
        embedder?.close()
    }

    private companion object {
        const val TAG = "RecognitionTest"
        const val THUMBNAIL_PX = 400
    }
}
