package it.artlens.mobile.benchmark

import org.opencv.calib3d.Calib3d
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.MatOfDMatch
import org.opencv.core.MatOfKeyPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.features2d.BFMatcher
import org.opencv.features2d.SIFT

class SiftFeatures(val points: List<Point>, val descriptors: Mat)

/** Baseline with the same rules as the ORB pipeline: ratio 0.8, one match per reference point, MAGSAC 5 px. */
object SiftBaseline {
    private const val MAX_FEATURES = 1500

    fun extract(gray: Mat): SiftFeatures {
        val sift = SIFT.create(MAX_FEATURES)
        val noMask = Mat()
        val keypoints = MatOfKeyPoint()
        val descriptors = Mat()
        sift.detectAndCompute(gray, noMask, keypoints, descriptors)
        val points = keypoints.toArray().map { it.pt }
        noMask.release()
        keypoints.release()
        return SiftFeatures(points, descriptors)
    }

    /** Number of points that agree with one perspective transformation. */
    fun inliers(photo: SiftFeatures, reference: SiftFeatures): Int {
        if (photo.points.size < 2 || reference.points.size < 2) return 0
        val pairs = mutableListOf<MatOfDMatch>()
        BFMatcher.create(Core.NORM_L2, false).knnMatch(photo.descriptors, reference.descriptors, pairs, 2)
        val good = pairs.map { it.toArray() }
            .filter { it.size == 2 && it[0].distance < 0.8f * it[1].distance }
            .map { it[0] }
            .groupBy { it.trainIdx }
            .map { (_, same) -> same.minBy { it.distance } }
        pairs.forEach { it.release() }
        if (good.size < 4) return 0
        val from = MatOfPoint2f(*good.map { reference.points[it.trainIdx] }.toTypedArray())
        val to = MatOfPoint2f(*good.map { photo.points[it.queryIdx] }.toTypedArray())
        val mask = Mat()
        val homography = Calib3d.findHomography(from, to, Calib3d.USAC_MAGSAC, 5.0, mask)
        val count = if (homography.empty()) 0 else Core.countNonZero(mask)
        listOf(from, to, mask, homography).forEach { it.release() }
        return count
    }
}
