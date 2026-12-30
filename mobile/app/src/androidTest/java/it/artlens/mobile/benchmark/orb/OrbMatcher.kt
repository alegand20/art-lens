package it.artlens.mobile.benchmark.orb

import org.opencv.calib3d.Calib3d
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.DMatch
import org.opencv.core.Mat
import org.opencv.core.MatOfDMatch
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.features2d.BFMatcher

/**
 * @property goodMatches descriptor matches left after the ratio test, one per reference keypoint.
 * @property inliers matches that agree with a single perspective transformation (RANSAC, MAGSAC variant).
 */
data class MatchResult(val goodMatches: Int, val inliers: Int)

/** Compares a photo with a reference: Hamming distance, ratio test, then geometric check with RANSAC. */
class OrbMatcher(private val config: Config = Config()) {

    /** PROVISIONAL values, to be tuned on real photos (architecture 6.5). */
    data class Config(
        val maxDistanceRatio: Float = 0.8f,
        val ransacThresholdPx: Double = 5.0,
    )

    fun match(photo: OrbFeatures, reference: OrbFeatures): MatchResult {
        if (photo.count < 2 || reference.count < 2) return MatchResult(0, 0)
        val good = findGoodMatches(photo, reference)
        return MatchResult(good.size, countInliers(photo, reference, good))
    }

    private fun findGoodMatches(photo: OrbFeatures, reference: OrbFeatures): List<DMatch> {
        val photoDescriptors = photo.descriptorMat()
        val referenceDescriptors = reference.descriptorMat()
        val matcher = BFMatcher.create(Core.NORM_HAMMING, false)
        val pairs = mutableListOf<MatOfDMatch>()
        try {
            matcher.knnMatch(photoDescriptors, referenceDescriptors, pairs, 2)
            return pairs.map { it.toArray() }
                .filter { it.size == 2 && it[0].distance < config.maxDistanceRatio * it[1].distance }
                .map { it[0] }
                // Many photo points on one reference point would create a fake geometric agreement.
                .groupBy { it.trainIdx }
                .map { (_, sameReferencePoint) -> sameReferencePoint.minBy { it.distance } }
        } finally {
            pairs.forEach { it.release() }
            photoDescriptors.release()
            referenceDescriptors.release()
            matcher.clear()
        }
    }

    private fun countInliers(photo: OrbFeatures, reference: OrbFeatures, matches: List<DMatch>): Int {
        if (matches.size < MIN_POINTS_FOR_HOMOGRAPHY) return 0
        val from = MatOfPoint2f(*matches.map { reference.point(it.trainIdx) }.toTypedArray())
        val to = MatOfPoint2f(*matches.map { photo.point(it.queryIdx) }.toTypedArray())
        val mask = Mat()
        // MAGSAC is a faster RANSAC variant: same recognitions on the reference photos, much less time.
        val homography = Calib3d.findHomography(from, to, Calib3d.USAC_MAGSAC, config.ransacThresholdPx, mask)
        try {
            return if (homography.empty()) 0 else Core.countNonZero(mask)
        } finally {
            listOf(from, to, mask, homography).forEach { it.release() }
        }
    }

    private fun OrbFeatures.descriptorMat() =
        Mat(count, DESCRIPTOR_BYTES, CvType.CV_8U).also { it.put(0, 0, descriptors) }

    private fun OrbFeatures.point(index: Int) =
        Point(keypointsXy[2 * index].toDouble(), keypointsXy[2 * index + 1].toDouble())

    private companion object {
        const val MIN_POINTS_FOR_HOMOGRAPHY = 4
    }
}
