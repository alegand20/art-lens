package it.artlens.mobile.benchmark.orb

import org.opencv.core.Mat
import org.opencv.core.MatOfKeyPoint
import org.opencv.features2d.ORB

/** Computes `orb-v1` features. Every parameter is explicit: any change needs a new version in the contract. */
object OrbExtractor {

    private const val ORB_V1_FEATURES = 500

    /**
     * @param grayImage output of [ImagePreprocessor.preprocess].
     * @param maxFeatures only for experiments: with another value the result is not `orb-v1`.
     */
    fun extract(grayImage: Mat, maxFeatures: Int = ORB_V1_FEATURES): OrbFeatures {
        val orb = ORB.create(
            /* nfeatures = */ maxFeatures,
            /* scaleFactor = */ 1.2f,
            /* nlevels = */ 8,
            /* edgeThreshold = */ 31,
            /* firstLevel = */ 0,
            /* WTA_K = */ 2,
            /* scoreType = */ ORB.HARRIS_SCORE,
            /* patchSize = */ 31,
            /* fastThreshold = */ 20,
        )
        val noMask = Mat()
        val keypoints = MatOfKeyPoint()
        val descriptors = Mat()
        try {
            orb.detectAndCompute(grayImage, noMask, keypoints, descriptors)
            val points = keypoints.toArray()
            val xy = FloatArray(points.size * 2)
            points.forEachIndexed { i, point ->
                xy[2 * i] = point.pt.x.toFloat()
                xy[2 * i + 1] = point.pt.y.toFloat()
            }
            val bytes = ByteArray(points.size * DESCRIPTOR_BYTES)
            if (points.isNotEmpty()) descriptors.get(0, 0, bytes)
            return OrbFeatures(grayImage.cols(), grayImage.rows(), xy, bytes)
        } finally {
            noMask.release()
            keypoints.release()
            descriptors.release()
            orb.clear()
        }
    }
}
