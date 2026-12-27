package it.artlens.mobile.orbtest

import android.app.Application
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.Log
import android.util.Size
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import it.artlens.mobile.orb.LocalDecision
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.opencv.android.OpenCVLoader
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.math.max

data class PhotoResult(val number: Int, val thumbnail: Bitmap?, val report: OrbReport?, val error: String?)

data class OrbTestUiState(
    val loading: Boolean = true,
    val analyzing: Boolean = false,
    val catalog: List<ReferenceArtwork> = emptyList(),
    val results: List<PhotoResult> = emptyList(),
    val error: String? = null,
)

class OrbTestViewModel(application: Application) : AndroidViewModel(application) {
    private val experiment = OrbExperiment()
    private val _state = MutableStateFlow(OrbTestUiState())
    val state: StateFlow<OrbTestUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            try {
                val catalog = withContext(Dispatchers.Default) {
                    if (!OpenCVLoader.initLocal()) throw IOException("OpenCV non si è caricato")
                    ReferenceCatalog(application.assets).load()
                }
                _state.update { it.copy(loading = false, catalog = catalog) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Cannot load the reference photos", e)
                _state.update { it.copy(loading = false, error = e.message ?: "Errore nel caricamento") }
            }
        }
    }

    fun analyze(photos: List<Uri>) {
        if (photos.isEmpty() || _state.value.analyzing) return
        val catalog = _state.value.catalog
        _state.update { it.copy(analyzing = true, results = emptyList()) }
        viewModelScope.launch {
            // One at a time, so that the measured times are not affected by the other photos.
            photos.forEachIndexed { index, uri ->
                val result = analyzeOne(index + 1, uri, catalog)
                _state.update { it.copy(results = it.results + result) }
            }
            _state.update { it.copy(analyzing = false) }
        }
    }

    private suspend fun analyzeOne(number: Int, uri: Uri, catalog: List<ReferenceArtwork>): PhotoResult = try {
        val bytes = withContext(Dispatchers.IO) {
            getApplication<Application>().contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: throw IOException("Foto non leggibile")
        }
        withContext(Dispatchers.Default) {
            val report = experiment.run(bytes, catalog)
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
    private fun log(number: Int, report: OrbReport) = report.variants.forEach { run ->
        val outcome = when (val decision = run.decision) {
            is LocalDecision.Recognized -> "recognized ${decision.artworkId}"
            is LocalDecision.AskEdge -> "ask_edge ${decision.reason.name.lowercase()}"
        }
        val top = run.ranking.take(3).joinToString { "${it.name}=${it.inliers}/${it.goodMatches}" }
        Log.i(
            TAG,
            "photo=$number points=${run.variant.maxFeatures} outcome=[$outcome] keypoints=${run.keypoints} " +
                "top_inliers_matches=[$top] comparisons=${report.comparisons} " +
                "prepare_ms=${report.prepareTime.inWholeMilliseconds} " +
                "extract_ms=${run.extractTime.inWholeMilliseconds} match_ms=${run.matchTime.inWholeMilliseconds}",
        )
    }

    private companion object {
        const val TAG = "OrbTest"
        const val THUMBNAIL_PX = 400
    }
}
