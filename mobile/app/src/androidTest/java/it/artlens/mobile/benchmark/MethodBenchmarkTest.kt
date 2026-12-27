package it.artlens.mobile.benchmark

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import it.artlens.mobile.benchmark.orb.ImagePreprocessor
import it.artlens.mobile.benchmark.orb.OrbExtractor
import it.artlens.mobile.benchmark.orb.OrbMatcher
import it.artlens.mobile.recognition.CandidateScore
import it.artlens.mobile.recognition.ImageEmbedder
import it.artlens.mobile.recognition.LocalDecision
import it.artlens.mobile.recognition.RecognitionDecision
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.opencv.android.OpenCVLoader
import org.opencv.core.Mat
import java.io.File
import java.util.Locale
import kotlin.time.TimedValue
import kotlin.time.measureTimedValue

/**
 * Compares ORB, SIFT and DINOv2 Small on the same photos, references and phone.
 * Needs the folder `test-photos` of the app; writes `benchmark.csv` next to it.
 * The acceptance rules were fixed before looking at the results of the new photos.
 */
@RunWith(AndroidJUnit4::class)
class MethodBenchmarkTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val folder = context.getExternalFilesDir(null)!!

    @Test
    fun compareMethods() {
        val photos = File(folder, "test-photos").listFiles().orEmpty().sortedBy { it.name }
        assumeTrue("No photos", photos.isNotEmpty())
        assertTrue(OpenCVLoader.initLocal())
        keepAppInForeground()

        ImageEmbedder(context.assets.open(ImageEmbedder.MODEL_ASSET).use { it.readBytes() }).use { embedder ->
            val orb = OrbMatcher()
            val methods = listOf(
                Method("orb_500", ::gray, { OrbExtractor.extract(it, 500) }, { a, b -> orb.match(a, b).inliers.toFloat() }, ::acceptPoints),
                Method("orb_1500", ::gray, { OrbExtractor.extract(it, 1500) }, { a, b -> orb.match(a, b).inliers.toFloat() }, ::acceptPoints),
                Method("sift_1500", ::gray, SiftBaseline::extract, { a, b -> SiftBaseline.inliers(a, b).toFloat() }, ::acceptPoints),
                Method("dinov2_small", embedder::preprocess, embedder::embed, ::dot, ::acceptSimilarity),
            )
            val references = referenceFiles()
            methods.forEach { it.loadReferences(references) }

            val csv = File(folder, "benchmark.csv")
            csv.writeText("photo;method;first;first_score;second;second_score;accepted;open_ms;features_ms;compare_ms\n")
            for (photo in photos) {
                val bytes = photo.readBytes()
                methods.forEach { csv.appendText("${photo.nameWithoutExtension};${it.recognize(bytes)}\n") }
            }
        }
    }

    private fun acceptPoints(best: Float, second: Float) = best >= 15f && best >= 1.5f * second

    /** Thresholds of the published benchmark. The app now uses stricter ones, see benchmark/RESULTS.md. */
    private fun acceptSimilarity(best: Float, second: Float): Boolean =
        RecognitionDecision(minSimilarity = 0.65f, minMargin = 0.10f)
            .decide(listOf(CandidateScore("best", best), CandidateScore("second", second))) is LocalDecision.Recognized

    private fun gray(photo: ByteArray): Mat = ImagePreprocessor.preprocess(photo)

    private fun dot(a: FloatArray, b: FloatArray): Float {
        var sum = 0f
        for (i in a.indices) sum += a[i] * b[i]
        return sum
    }

    private fun referenceFiles(): List<Pair<String, List<ByteArray>>> {
        fun asset(name: String) = context.assets.open("reference_photos/$name").use { it.readBytes() }
        val artworks = JSONObject(asset("manifest.json").decodeToString()).getJSONArray("artworks")
        return List(artworks.length()) { i ->
            val artwork = artworks.getJSONObject(i)
            val files = artwork.getJSONArray("references")
            artwork.getString("name") to List(files.length()) { j -> asset(files.getJSONObject(j).getString("file")) }
        }
    }

    private class Method<I, F>(
        private val name: String,
        private val open: (ByteArray) -> I,
        private val features: (I) -> F,
        private val compare: (F, F) -> Float,
        private val accept: (Float, Float) -> Boolean,
    ) {
        private var catalog: List<Pair<String, List<F>>> = emptyList()

        fun loadReferences(files: List<Pair<String, List<ByteArray>>>) {
            catalog = files.map { (artwork, photos) -> artwork to photos.map { features(open(it)) } }
        }

        /** One CSV line, without the photo name. */
        fun recognize(photo: ByteArray): String {
            val input = measureTimedValue { open(photo) }
            val vector = measureTimedValue { features(input.value) }
            val ranking = measureTimedValue {
                catalog.map { (artwork, references) -> artwork to references.maxOf { compare(vector.value, it) } }
                    .sortedByDescending { it.second }
            }
            val (first, second) = ranking.value
            return listOf(
                name, first.first, first.second.text(), second.first, second.second.text(),
                accept(first.second, second.second), input.ms(), vector.ms(), ranking.ms(),
            ).joinToString(";")
        }

        private fun Float.text() = "%.3f".format(Locale.ROOT, this)

        private fun TimedValue<*>.ms() = "%.1f".format(Locale.ROOT, duration.inWholeMicroseconds / 1000.0)
    }
}
