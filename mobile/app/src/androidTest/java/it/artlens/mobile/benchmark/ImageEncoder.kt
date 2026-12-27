package it.artlens.mobile.benchmark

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
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.roundToInt

/** Turns a photo into a normalized vector: similar artworks have a high dot product. */
class ImageEncoder(modelPath: String, private val side: Int, options: OrtSession.SessionOptions) : AutoCloseable {
    private val environment = OrtEnvironment.getEnvironment()
    private val session = environment.createSession(modelPath, options)

    fun encode(input: FloatBuffer): FloatArray =
        OnnxTensor.createTensor(environment, input, longArrayOf(1, 3, side.toLong(), side.toLong())).use { tensor ->
            session.run(mapOf("image" to tensor)).use { result ->
                @Suppress("UNCHECKED_CAST")
                (result[0].value as Array<FloatArray>)[0]
            }
        }

    /** The whole photo inside a square with a neutral border, then the ImageNet normalization. */
    fun preprocess(encodedImage: ByteArray): FloatBuffer {
        val source = ImageDecoder.createSource(ByteBuffer.wrap(encodedImage))
        val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            // Decoding a smaller image is much faster and keeps far more detail than the model needs.
            decoder.setTargetSampleSize(max(1, max(info.size.width, info.size.height) / (side * 4)))
        }
        val argb = if (bitmap.config == Bitmap.Config.ARGB_8888) bitmap else bitmap.copy(Bitmap.Config.ARGB_8888, false)
        val rgba = Mat()
        Utils.bitmapToMat(argb, rgba)
        val rgb = Mat()
        Imgproc.cvtColor(rgba, rgb, Imgproc.COLOR_RGBA2RGB)
        val scale = side.toDouble() / max(rgb.cols(), rgb.rows())
        val width = max(1, (rgb.cols() * scale).roundToInt())
        val height = max(1, (rgb.rows() * scale).roundToInt())
        val small = Mat()
        Imgproc.resize(rgb, small, Size(width.toDouble(), height.toDouble()), 0.0, 0.0, Imgproc.INTER_AREA)
        val top = (side - height) / 2
        val left = (side - width) / 2
        val square = Mat()
        Core.copyMakeBorder(
            small, square, top, side - height - top, left, side - width - left, Core.BORDER_CONSTANT, NEUTRAL,
        )
        val pixels = ByteArray(side * side * 3)
        square.get(0, 0, pixels)
        listOf(rgba, rgb, small, square).forEach { it.release() }

        val input = ByteBuffer.allocateDirect(pixels.size * Float.SIZE_BYTES)
            .order(ByteOrder.nativeOrder()).asFloatBuffer()
        for (channel in 0 until 3) {
            for (i in 0 until side * side) {
                val value = (pixels[3 * i + channel].toInt() and 0xFF) / 255f
                input.put((value - MEAN[channel]) / STD[channel])
            }
        }
        input.rewind()
        return input
    }

    override fun close() = session.close()

    private companion object {
        val NEUTRAL = Scalar(124.0, 116.0, 104.0)
        val MEAN = floatArrayOf(0.485f, 0.456f, 0.406f)
        val STD = floatArrayOf(0.229f, 0.224f, 0.225f)
    }
}
