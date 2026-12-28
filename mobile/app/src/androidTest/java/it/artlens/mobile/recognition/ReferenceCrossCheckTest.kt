package it.artlens.mobile.recognition

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import it.artlens.mobile.keepAppInForeground
import it.artlens.mobile.loadReferencePhotos
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.opencv.android.OpenCVLoader

/**
 * Uses every real reference photo as if it were a user photo, after removing it from the catalogue.
 * It fails when a photo is taken for another artwork. It is not the final evaluation, which needs
 * photos that are not references.
 */
@RunWith(AndroidJUnit4::class)
class ReferenceCrossCheckTest {

    @Test
    fun noReferenceIsTakenForAnotherArtwork() {
        assertTrue(OpenCVLoader.initLocal())
        val references = loadReferencePhotos()
        assumeTrue("Reference photos not downloaded", references.isNotEmpty())
        keepAppInForeground()
        val assets = InstrumentationRegistry.getInstrumentation().targetContext.assets
        val catalog = ImageEmbedder(assets.open(ImageEmbedder.MODEL_ASSET).use { it.readBytes() }).use { embedder ->
            references.map { artwork ->
                ArtworkVectors(artwork.artworkId, artwork.photos.map { embedder.embed(embedder.preprocess(it)) })
            }
        }

        val outcomes = catalog.flatMap { artwork ->
            artwork.vectors.map { photo ->
                val others = catalog.map { other -> ArtworkVectors(other.artworkId, other.vectors.filter { it !== photo }) }
                val ranking = rankArtworks(photo, others)
                val outcome = when (val decision = RecognitionDecision().decide(ranking, completeList = true)) {
                    is LocalDecision.AskEdge -> "ask_edge"
                    is LocalDecision.Recognized -> if (decision.artworkId == artwork.artworkId) "correct" else "WRONG"
                }
                Log.i(TAG, "$outcome ${artwork.artworkId} | ${ranking.take(2)}")
                outcome
            }
        }
        Log.i(TAG, "summary ${outcomes.groupingBy { it }.eachCount()}")
        assertTrue("Wrong identifications, see $TAG in logcat", "WRONG" !in outcomes)
    }

    private companion object {
        const val TAG = "ReferenceCrossCheck"
    }
}
