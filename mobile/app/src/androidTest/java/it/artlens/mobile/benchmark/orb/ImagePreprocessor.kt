package it.artlens.mobile.benchmark.orb

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import org.opencv.android.Utils
import org.opencv.core.Mat
import org.opencv.core.MatOfByte
import org.opencv.core.Size
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.roundToInt

/** Input rules of `orb-v1`: EXIF applied, grayscale, longest side at most 800 px, never enlarged, INTER_AREA. */
object ImagePreprocessor {
    const val MAX_SIDE_PX = 800

    /** Returns a grayscale image that the caller must release. */
    fun preprocess(encodedImage: ByteArray): Mat {
        val gray = decodeGray(encodedImage)
        val longestSide = max(gray.cols(), gray.rows())
        if (longestSide <= MAX_SIDE_PX) return gray

        val scale = MAX_SIDE_PX.toDouble() / longestSide
        val size = Size(
            max(1, (gray.cols() * scale).roundToInt()).toDouble(),
            max(1, (gray.rows() * scale).roundToInt()).toDouble(),
        )
        val resized = Mat()
        Imgproc.resize(gray, resized, size, 0.0, 0.0, Imgproc.INTER_AREA)
        gray.release()
        return resized
    }

    private fun decodeGray(encodedImage: ByteArray): Mat {
        // Same call available to the edge in Python: it also applies the EXIF orientation.
        val buffer = MatOfByte(*encodedImage)
        val gray = Imgcodecs.imdecode(buffer, Imgcodecs.IMREAD_GRAYSCALE)
        buffer.release()
        if (!gray.empty()) return gray
        gray.release()
        return decodeWithAndroid(encodedImage)
    }

    /** OpenCV cannot read HEIC photos, which some phones save by default. ImageDecoder applies EXIF too. */
    private fun decodeWithAndroid(encodedImage: ByteArray): Mat {
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(encodedImage))) { decoder, _, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        val argb = if (bitmap.config == Bitmap.Config.ARGB_8888) bitmap else bitmap.copy(Bitmap.Config.ARGB_8888, false)
            ?: throw IOException("Unsupported image format")
        val rgba = Mat()
        val gray = Mat()
        Utils.bitmapToMat(argb, rgba)
        Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY)
        rgba.release()
        return gray
    }
}
