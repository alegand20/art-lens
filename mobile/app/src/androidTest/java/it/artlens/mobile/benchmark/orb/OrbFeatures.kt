package it.artlens.mobile.benchmark.orb

const val ORB_VERSION = "orb-v1"
const val DESCRIPTOR_BYTES = 32

/**
 * ORB features of one image, in the same layout as the `OrbFeatures` schema of the API contract.
 * It holds plain arrays, so it can be stored in Room or decoded from JSON without OpenCV.
 *
 * @property keypointsXy `n` pairs x, y in pixels of the preprocessed image.
 * @property descriptors `n x 32` bytes, row-major.
 */
class OrbFeatures(
    val width: Int,
    val height: Int,
    val keypointsXy: FloatArray,
    val descriptors: ByteArray,
) {
    val count: Int = keypointsXy.size / 2

    init {
        require(keypointsXy.size == count * 2) { "keypointsXy must contain x, y pairs" }
        require(descriptors.size == count * DESCRIPTOR_BYTES) { "Expected $DESCRIPTOR_BYTES bytes per keypoint" }
    }
}
