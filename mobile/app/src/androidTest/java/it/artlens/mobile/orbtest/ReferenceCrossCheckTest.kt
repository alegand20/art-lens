package it.artlens.mobile.orbtest

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import it.artlens.mobile.orb.LocalDecision
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.opencv.android.OpenCVLoader

/**
 * Uses every real reference photo as if it were a user photo, after removing it from the catalogue.
 * It prints a first indication in the log and only fails on a wrong identification of an artwork.
 * It is not the final evaluation, which needs photos that are not references.
 */
@RunWith(AndroidJUnit4::class)
class ReferenceCrossCheckTest {

    @Test
    fun orbV1NeverTakesAPhotoForAnotherArtwork() = crossCheck(OrbVariant.ORB_V1)

    @Test
    fun experiment1500NeverTakesAPhotoForAnotherArtwork() = crossCheck(OrbVariant.EXPERIMENT_1500)

    private fun crossCheck(variant: OrbVariant) {
        assertTrue(OpenCVLoader.initLocal())
        val catalog = ReferenceCatalog(InstrumentationRegistry.getInstrumentation().targetContext.assets).load()
        assumeTrue("Reference photos not downloaded", catalog.isNotEmpty())

        val experiment = OrbExperiment()
        val outcomes = catalog.flatMap { artwork ->
            artwork.references.map { photo ->
                val others = catalog.map { it.copy(references = it.references - photo) }
                val ranking = experiment.rank(photo.features.getValue(variant), others, variant)
                val decision = experiment.decide(ranking)
                val own = ranking.firstOrNull { it.artworkId == artwork.artworkId }?.inliers ?: 0
                val bestOther = ranking.filter { it.artworkId != artwork.artworkId }.maxOf { it.inliers }
                val outcome = when {
                    decision !is LocalDecision.Recognized -> "ask_edge"
                    decision.artworkId == artwork.artworkId -> "correct"
                    else -> "WRONG"
                }
                Log.i(TAG, "$variant $outcome own=$own best_other=$bestOther ${artwork.name} | ${photo.file}")
                outcome
            }
        }
        Log.i(TAG, "$variant summary ${outcomes.groupingBy { it }.eachCount()}")
        assertTrue("Wrong identifications, see $TAG in logcat", "WRONG" !in outcomes)
    }

    private companion object {
        const val TAG = "OrbCrossCheck"
    }
}
