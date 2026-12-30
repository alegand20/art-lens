package it.artlens.mobile.search

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlin.random.Random

/** On synthetic images. */
@RunWith(AndroidJUnit4::class)
class UploadPhotoTest {

    @Test
    fun positionIsRemovedAndRotationApplied() {
        val original = withHiddenData(halfRedHalfBlue(400, 200))
        val before = ExifInterface(ByteArrayInputStream(original))
        assertTrue("the test photo must have a position", before.latLong != null)

        val sent = uploadJpeg(original)
        val after = ExifInterface(ByteArrayInputStream(sent))
        assertNull(after.latLong)
        assertNull(after.getAttribute(ExifInterface.TAG_MODEL))
        val bitmap = BitmapFactory.decodeByteArray(sent, 0, sent.size)
        assertEquals(200 to 400, bitmap.width to bitmap.height)
        // Turned clockwise, the left side goes to the top.
        assertTrue(Color.red(bitmap.getPixel(100, 50)) > 200)
        assertTrue(Color.blue(bitmap.getPixel(100, 350)) > 200)
    }

    @Test
    fun bigPhotosAreReducedAndSmallOnesAreNotEnlarged() {
        assertEquals(1920 to 960, sizeOf(uploadJpeg(jpeg(halfRedHalfBlue(4000, 2000)))))
        assertEquals(300 to 100, sizeOf(uploadJpeg(jpeg(halfRedHalfBlue(300, 100)))))
    }

    @Test
    fun theLimitOfTheContractIsRespected() {
        // Noise is the worst case for JPEG.
        val random = Random(1)
        val noise = Bitmap.createBitmap(IntArray(1920 * 1920) { random.nextInt() or (0xFF shl 24) }, 1920, 1920, Bitmap.Config.ARGB_8888)
        val sent = uploadJpeg(jpeg(noise))
        assertTrue("${sent.size} bytes", sent.size <= MAX_UPLOAD_BYTES)
        assertThrows(IOException::class.java) { uploadJpeg(jpeg(noise), maxBytes = 1000) }
    }

    @Test
    fun theSamePhotoGivesTheSameBytes() {
        val original = jpeg(halfRedHalfBlue(400, 200))
        assertArrayEquals(uploadJpeg(original), uploadJpeg(original))
    }

    @Test
    fun aBrokenFileIsAnError() {
        assertThrows(IOException::class.java) { uploadJpeg(ByteArray(100)) }
    }

    private fun halfRedHalfBlue(width: Int, height: Int): Bitmap = Bitmap.createBitmap(
        IntArray(width * height) { if (it % width < width / 2) Color.RED else Color.BLUE }, width, height, Bitmap.Config.ARGB_8888,
    )

    private fun jpeg(bitmap: Bitmap): ByteArray =
        ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }.toByteArray()

    /** Like a gallery photo: position, phone model and a rotation to apply. */
    private fun withHiddenData(bitmap: Bitmap): ByteArray {
        val file = File.createTempFile("upload", ".jpg", InstrumentationRegistry.getInstrumentation().targetContext.cacheDir)
        try {
            file.writeBytes(jpeg(bitmap))
            ExifInterface(file).apply {
                setAttribute(ExifInterface.TAG_GPS_LATITUDE, "41/1,53/1,24/1")
                setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, "N")
                setAttribute(ExifInterface.TAG_GPS_LONGITUDE, "12/1,29/1,32/1")
                setAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF, "E")
                setAttribute(ExifInterface.TAG_MODEL, "Test phone")
                setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
                saveAttributes()
            }
            return file.readBytes()
        } finally {
            file.delete()
        }
    }

    private val ExifInterface.latLong: FloatArray?
        get() = FloatArray(2).takeIf { getLatLong(it) }

    private fun sizeOf(jpeg: ByteArray): Pair<Int, Int> =
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size).let { it.width to it.height }
}
