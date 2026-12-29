package it.artlens.mobile.recognition

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Describes a whole photo with one vector of [DIMENSIONS] numbers and length 1, using DINOv2 Small.
 * Model file and preprocessing must be the same for photos and references: any change makes the old vectors useless.
 *
 * @param model content of the ONNX file made by tools/export_dinov2.py.
 */
class ImageEmbedder(model: ByteArray) : AutoCloseable {
    private val environment = OrtEnvironment.getEnvironment()
    private val session = OrtSession.SessionOptions().use { options ->
        options.setIntraOpNumThreads(THREADS)
        environment.createSession(model, options)
    }

    /** @param input output of [preprocess]. */
    fun embed(input: FloatBuffer): FloatArray =
        OnnxTensor.createTensor(environment, input, longArrayOf(1, 3, SIDE.toLong(), SIDE.toLong())).use { tensor ->
            session.run(mapOf("image" to tensor)).use { result ->
                @Suppress("UNCHECKED_CAST")
                (result[0].value as Array<FloatArray>)[0]
            }
        }

    fun preprocess(encodedImage: ByteArray): FloatBuffer = preprocess(decodeReduced(encodedImage))

    /**
     * The whole photo inside a square with a neutral border, then the ImageNet normalization.
     *
     * @param photo output of [decodeReduced].
     */
    fun preprocess(photo: Bitmap): FloatBuffer {
        val rgba = Mat()
        Utils.bitmapToMat(photo, rgba)
        val rgb = Mat()
        Imgproc.cvtColor(rgba, rgb, Imgproc.COLOR_RGBA2RGB)
        val longest = max(rgb.cols(), rgb.rows())
        val width = scaledSide(rgb.cols(), longest, SIDE)
        val height = scaledSide(rgb.rows(), longest, SIDE)
        val small = Mat()
        Imgproc.resize(rgb, small, Size(width.toDouble(), height.toDouble()), 0.0, 0.0, Imgproc.INTER_AREA)
        val top = (SIDE - height) / 2
        val left = (SIDE - width) / 2
        val square = Mat()
        Core.copyMakeBorder(
            small, square, top, SIDE - height - top, left, SIDE - width - left, Core.BORDER_CONSTANT, NEUTRAL_RGB,
        )
        val pixels = ByteArray(SIDE * SIDE * 3)
        square.get(0, 0, pixels)
        listOf(rgba, rgb, small, square).forEach { it.release() }
        return normalize(pixels)
    }

    /** From interleaved RGB bytes to the three separate channels that the model expects. */
    private fun normalize(pixels: ByteArray): FloatBuffer {
        val input = ByteBuffer.allocateDirect(pixels.size * Float.SIZE_BYTES)
            .order(ByteOrder.nativeOrder()).asFloatBuffer()
        for (channel in 0 until 3) {
            for (i in 0 until SIDE * SIDE) {
                val value = (pixels[3 * i + channel].toInt() and 0xFF) / 255f
                input.put((value - MEAN[channel]) / STD[channel])
            }
        }
        input.rewind()
        return input
    }

    override fun close() = session.close()

    companion object {
        const val DIMENSIONS = 384

        /** `embedding_version` of the API contract: model file and preprocessing of this class. */
        const val VERSION = "dinov2s-224-v1"
        const val MODEL_ASSET = "models/dinov2s_224_int8.onnx"
        private const val THREADS = 4
        private val NEUTRAL_RGB = Scalar(124.0, 116.0, 104.0)
        private val MEAN = floatArrayOf(0.485f, 0.456f, 0.406f)
        private val STD = floatArrayOf(0.229f, 0.224f, 0.225f)
    }
}

/** Side of the square that the model expects. */
private const val SIDE = 224

/** The photo with EXIF applied, for the model and for [measureQuality]. */
fun decodeReduced(encodedImage: ByteArray): Bitmap {
    val source = ImageDecoder.createSource(ByteBuffer.wrap(encodedImage))
    val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        // Decoding a smaller image is much faster and keeps far more detail than the model needs.
        decoder.setTargetSampleSize(max(1, max(info.size.width, info.size.height) / (SIDE * 4)))
    }
    if (bitmap.config == Bitmap.Config.ARGB_8888) return bitmap
    return bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: throw IOException("Unsupported image format")
}

/**
 * Length of a side when the longest one becomes [target]. Halves go up, as on the edge. The multiplication comes first:
 * dividing first loses some exact halves, for example 45 of 320 would become 31 and not 32.
 */
fun scaledSide(side: Int, longest: Int, target: Int): Int = max(1, (side * target.toDouble() / longest).roundToInt())
