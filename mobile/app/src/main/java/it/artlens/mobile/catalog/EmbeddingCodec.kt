package it.artlens.mobile.catalog

import it.artlens.mobile.recognition.ImageEmbedder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import kotlin.math.abs
import kotlin.math.sqrt

/** Vectors as in the API contract: `float32` values, little-endian, length 1. The database keeps the same bytes. */
object EmbeddingCodec {
    private const val BYTES = ImageEmbedder.DIMENSIONS * Float.SIZE_BYTES
    private const val LENGTH_TOLERANCE = 0.01f

    /** @throws IllegalArgumentException when the text is not a vector of the contract. */
    fun bytesFromBase64(text: String): ByteArray {
        val bytes = Base64.getDecoder().decode(text)
        val vector = fromBytes(bytes)
        val length = sqrt(vector.fold(0f) { sum, x -> sum + x * x })
        // Written so that it also refuses NaN.
        require(abs(length - 1f) <= LENGTH_TOLERANCE) { "The vector has length $length instead of 1" }
        return bytes
    }

    fun fromBytes(bytes: ByteArray): FloatArray {
        require(bytes.size == BYTES) { "The vector has ${bytes.size} bytes instead of $BYTES" }
        val floats = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        return FloatArray(ImageEmbedder.DIMENSIONS).also(floats::get)
    }
}
