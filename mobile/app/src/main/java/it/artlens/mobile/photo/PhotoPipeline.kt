package it.artlens.mobile.photo

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.os.SystemClock
import android.util.Log
import android.util.Size
import it.artlens.mobile.catalog.LocalCatalog
import it.artlens.mobile.location.Heading
import it.artlens.mobile.location.SearchArea
import it.artlens.mobile.location.towards
import it.artlens.mobile.location.within
import it.artlens.mobile.nodes.EdgeNode
import it.artlens.mobile.recognition.CaptureMode
import it.artlens.mobile.recognition.LocalDecision
import it.artlens.mobile.recognition.PhotoQuality
import it.artlens.mobile.recognition.decodeReduced
import it.artlens.mobile.recognition.measureQuality
import it.artlens.mobile.search.PhotoSearch
import it.artlens.mobile.search.SearchFailure
import it.artlens.mobile.search.SearchRequest
import it.artlens.mobile.search.SearchStep
import it.artlens.mobile.search.uploadJpeg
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
import kotlinx.coroutines.withContext
import org.opencv.core.CvException

/**
 * The path of one photo: comparison on the phone, then search on the edges and on the cloud. The photos of the user and the
 * ones of the measures go through the same code, otherwise the measures would say nothing about the app.
 */
class PhotoPipeline(private val photoSearch: PhotoSearch) {

    /**
     * @param catalog the one saved on the phone: only the artworks inside [area] are used.
     * @param area null when the position is not usable or does not matter.
     * @param direct not null when the phone must not compare the photo.
     */
    suspend fun compare(
        number: Int,
        photo: suspend () -> ByteArray,
        recognizer: PhotoRecognizer,
        catalog: LocalCatalog?,
        area: SearchArea?,
        heading: Heading?,
        direct: DirectToEdge?,
        capturedAt: Instant,
    ): PhotoResult = try {
        val bytes = photo()
        withContext(Dispatchers.Default) {
            val near = area?.let { catalog?.within(it) }
            val reason = when {
                direct != null -> direct
                area == null -> DirectToEdge.NO_POSITION
                near == null || near.cards.isEmpty() -> DirectToEdge.NOTHING_NEARBY
                !near.isComparable -> DirectToEdge.OTHER_MODEL
                else -> null
            }
            val simulated = area?.simulated ?: false
            val opened = measureTimedValue { decodeReduced(bytes) }
            val quality = quality(number, opened.value)
            val report = if (reason == null) recognizer.recognize(opened.value, opened.duration, near!!) else null
            log(number, if (area == null) CaptureMode.IMAGE_ONLY else CaptureMode.ON_SITE, simulated, heading, report, reason)
            // The most similar ones first, then the ones that the phone could not compare.
            val ordered = if (area == null) emptyList() else near?.cards.orEmpty().towards(area.center, heading)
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

    /**
     * @param nodes edges in order of preference, asked only when they are needed.
     * @param resumed not null when the cloud already has the photo: then it is only asked for the outcome.
     * @throws SearchFailure when nobody gives an outcome.
     * @throws IOException when the photo cannot be prepared.
     */
    suspend fun ask(
        number: Int,
        photo: suspend () -> ByteArray,
        request: SearchRequest,
        nodes: suspend () -> List<EdgeNode>,
        resumed: SearchFailure? = null,
        onStep: (SearchStep) -> Unit = {},
    ): SearchState.Answered {
        val start = now()
        var uploadBytes = 0
        val answer = if (resumed != null) {
            photoSearch.resume(resumed, request, onStep)
        } else {
            photoSearch.search(nodes(), request, onStep) {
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

    private fun now(): Duration = SystemClock.elapsedRealtimeNanos().nanoseconds

    private companion object {
        const val TAG = "RecognitionTest"

        /** Enough for the width of a phone. */
        const val THUMBNAIL_PX = 800
    }
}
