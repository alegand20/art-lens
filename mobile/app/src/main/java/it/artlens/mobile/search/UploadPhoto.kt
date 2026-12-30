package it.artlens.mobile.search

import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import it.artlens.mobile.recognition.scaledSide
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.math.max

/** Longest side of the photos sent, the same of the ones taken by the app. PROVISIONAL, to be agreed with edge and cloud. */
const val UPLOAD_SIDE_PX = 1920

/** Limit of the API contract. */
const val MAX_UPLOAD_BYTES = 5_000_000

/**
 * Any image as an upright JPEG, never enlarged nor cropped. It is written again from the pixels only, so the position
 * and the other hidden data of a gallery photo do not leave the phone.
 */
fun uploadJpeg(encodedImage: ByteArray, maxBytes: Int = MAX_UPLOAD_BYTES): ByteArray {
    val bitmap = decodeUpright(encodedImage)
    try {
        for (quality in QUALITIES) {
            val jpeg = ByteArrayOutputStream()
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, quality, jpeg)) throw IOException("Cannot write the JPEG")
            if (jpeg.size() <= maxBytes) return jpeg.toByteArray()
        }
    } finally {
        bitmap.recycle()
    }
    throw IOException("The photo is too large")
}

/** ImageDecoder already applies the EXIF rotation. */
private fun decodeUpright(encodedImage: ByteArray): Bitmap {
    val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(encodedImage))) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        // iPhone photos use wider colours, which a server could read as the wrong ones.
        decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
        val longest = max(info.size.width, info.size.height)
        if (longest > UPLOAD_SIDE_PX) {
            decoder.setTargetSize(
                scaledSide(info.size.width, longest, UPLOAD_SIDE_PX),
                scaledSide(info.size.height, longest, UPLOAD_SIDE_PX),
            )
        }
    }
    if (bitmap.config == Bitmap.Config.ARGB_8888) return bitmap
    val copy = bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: throw IOException("Unsupported image format")
    bitmap.recycle()
    return copy
}

private val QUALITIES = listOf(90, 75, 60)
