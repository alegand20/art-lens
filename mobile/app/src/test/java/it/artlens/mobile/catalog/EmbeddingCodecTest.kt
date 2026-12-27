package it.artlens.mobile.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

class EmbeddingCodecTest {

    @Test
    fun `values are read as little-endian floats`() {
        val vector = FloatArray(384).also { it[0] = 0.6f; it[383] = -0.8f }
        val decoded = EmbeddingCodec.fromBytes(EmbeddingCodec.bytesFromBase64(base64(vector)))
        assertEquals(0.6f, decoded[0])
        assertEquals(-0.8f, decoded[383])
    }

    @Test
    fun `wrong size, wrong length, not a number and not Base64 are refused`() {
        listOf(
            base64(FloatArray(383).also { it[0] = 1f }),
            base64(FloatArray(384)),
            base64(FloatArray(384).also { it[0] = 2f }),
            base64(FloatArray(384).also { it[0] = Float.NaN }),
            "not base64!",
        ).forEach { text ->
            assertThrows(IllegalArgumentException::class.java) { EmbeddingCodec.bytesFromBase64(text) }
        }
    }

    private fun base64(vector: FloatArray): String {
        val bytes = ByteBuffer.allocate(vector.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        vector.forEach(bytes::putFloat)
        return Base64.getEncoder().encodeToString(bytes.array())
    }
}
