package it.artlens.mobile.orbtest

import it.artlens.mobile.orb.CandidateScore
import it.artlens.mobile.orb.ImagePreprocessor
import it.artlens.mobile.orb.LocalDecision
import it.artlens.mobile.orb.OrbExtractor
import it.artlens.mobile.orb.OrbFeatures
import it.artlens.mobile.orb.OrbMatcher
import it.artlens.mobile.orb.RecognitionDecision
import org.opencv.core.Mat
import kotlin.time.Duration
import kotlin.time.TimeSource

data class RankedArtwork(val artworkId: String, val name: String, val inliers: Int, val goodMatches: Int)

data class VariantReport(
    val variant: OrbVariant,
    val keypoints: Int,
    val ranking: List<RankedArtwork>,
    val decision: LocalDecision,
    val extractTime: Duration,
    val matchTime: Duration,
)

data class OrbReport(val prepareTime: Duration, val comparisons: Int, val variants: List<VariantReport>)

/** Runs the local recognition on one photo with every variant and measures every step. */
class OrbExperiment(
    private val matcher: OrbMatcher = OrbMatcher(),
    private val decision: RecognitionDecision = RecognitionDecision(),
) {
    private val clock = TimeSource.Monotonic

    fun run(photo: ByteArray, catalog: List<ReferenceArtwork>): OrbReport {
        val start = clock.markNow()
        val gray = ImagePreprocessor.preprocess(photo)
        val prepareTime = start.elapsedNow()
        try {
            return OrbReport(
                prepareTime = prepareTime,
                comparisons = catalog.sumOf { it.references.size },
                variants = OrbVariant.entries.map { runVariant(gray, catalog, it) },
            )
        } finally {
            gray.release()
        }
    }

    private fun runVariant(gray: Mat, catalog: List<ReferenceArtwork>, variant: OrbVariant): VariantReport {
        val extractStart = clock.markNow()
        val features = OrbExtractor.extract(gray, variant.maxFeatures)
        val extractTime = extractStart.elapsedNow()

        val matchStart = clock.markNow()
        val ranking = rank(features, catalog, variant)
        val outcome = decide(ranking)
        return VariantReport(variant, features.count, ranking, outcome, extractTime, matchStart.elapsedNow())
    }

    /** The score of an artwork is the one of its best reference image. */
    fun rank(photo: OrbFeatures, catalog: List<ReferenceArtwork>, variant: OrbVariant): List<RankedArtwork> =
        catalog.mapNotNull { artwork ->
            artwork.references
                .map { matcher.match(photo, it.features.getValue(variant)) }
                .maxWithOrNull(compareBy({ it.inliers }, { it.goodMatches }))
                ?.let { RankedArtwork(artwork.artworkId, artwork.name, it.inliers, it.goodMatches) }
        }.sortedWith(compareByDescending<RankedArtwork> { it.inliers }.thenByDescending { it.goodMatches })

    fun decide(ranking: List<RankedArtwork>): LocalDecision =
        decision.decide(ranking.map { CandidateScore(it.artworkId, it.inliers) })
}
