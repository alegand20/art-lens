package it.artlens.mobile.recognition

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.opencv.android.OpenCVLoader
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

/** Runs the real model on SYNTHETIC images: it checks the code, not the accuracy on artworks. */
@RunWith(AndroidJUnit4::class)
class ImageEmbedderTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var embedder: ImageEmbedder

    @Before
    fun loadModel() {
        assertTrue(OpenCVLoader.initLocal())
        embedder = ImageEmbedder(context.assets.open(ImageEmbedder.MODEL_ASSET).use { it.readBytes() })
    }

    @After
    fun closeModel() = embedder.close()

    @Test
    fun vectorHasTheExpectedSizeAndLengthOne() {
        val vector = embed(jpeg(Color.RED, Color.BLUE))
        assertEquals(ImageEmbedder.DIMENSIONS, vector.size)
        assertEquals(1f, similarity(vector, vector), 0.001f)
    }

    @Test
    fun exifRotationIsApplied() {
        // The left half is red: rotated by 90 degrees clockwise, the top half must be red.
        val file = File.createTempFile("exif", ".jpg", context.cacheDir)
        try {
            file.writeBytes(jpeg(Color.RED, Color.BLUE))
            ExifInterface(file.path).apply {
                setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
                saveAttributes()
            }
            val red = embedder.preprocess(file.readBytes())
            val center = SIDE / 2
            assertTrue("top must be red", red[(center - 40) * SIDE + center] > 1f)
            assertTrue("bottom must not be red", red[(center + 40) * SIDE + center] < 0f)
        } finally {
            file.delete()
        }
    }

    @Test
    fun aFileThatIsNotAnImageIsRefused() {
        assertThrows(IOException::class.java) { embedder.preprocess("not an image".toByteArray()) }
    }

    private fun embed(photo: ByteArray) = embedder.embed(embedder.preprocess(photo))

    private fun similarity(a: FloatArray, b: FloatArray) =
        rankArtworks(a, listOf(ArtworkVectors("b", listOf(b)))).single().similarity

    private fun jpeg(left: Int, right: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(left)
        canvas.drawRect(200f, 0f, 400f, 300f, Paint().apply { color = right })
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }.toByteArray()
    }

    private companion object {
        const val SIDE = 224
    }
}
