package it.artlens.mobile.recognition

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import it.artlens.mobile.recognition.PhotoQuality.Problem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.random.Random

/** SYNTHETIC images: they check the measure, not the thresholds, which need real photos. */
@RunWith(AndroidJUnit4::class)
class PhotoQualityTest {
    @Before
    fun loadOpenCv() = assertTrue(OpenCVLoader.initLocal())

    @Test
    fun aSharpPhotoIsGood() = assertNull(measureQuality(facade()).problem)

    @Test
    fun aShakenPhotoIsBlurredInEveryDirection() {
        assertEquals(Problem.BLURRED, measureQuality(shaken(facade(), 40.0, 1.0)).problem)
        assertEquals(Problem.BLURRED, measureQuality(shaken(facade(), 1.0, 40.0)).problem)
        listOf(false, true).forEach { flipped ->
            val diagonal = Mat.eye(29, 29, CvType.CV_32F)
            if (flipped) Core.flip(diagonal, diagonal, 1)
            Core.multiply(diagonal, Scalar(1 / 29.0), diagonal)
            assertEquals(Problem.BLURRED, measureQuality(change(facade()) { Imgproc.filter2D(it, it, -1, diagonal) }).problem)
        }
    }

    @Test
    fun moreMovementIsLessSharp() {
        val values = listOf(1.0, 10.0, 20.0, 40.0).map { measureQuality(shaken(facade(), it, 1.0)).sharpness!! }
        assertEquals(values.sortedDescending(), values)
    }

    @Test
    fun lowContrastIsNotBlur() = assertNull(measureQuality(scaled(facade(), 0.3, 120.0)).problem)

    @Test
    fun darkIsNotTheSameAsNight() {
        assertEquals(Problem.TOO_DARK, measureQuality(scaled(facade(), 0.04, 0.0)).problem)
        // Black sky and street, with a lit monument in a tenth of the photo.
        val night = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        Canvas(night).run {
            drawColor(Color.BLACK)
            drawBitmap(facade(), null, android.graphics.Rect(250, 250, 650, 490), null)
        }
        assertNull(measureQuality(night).problem)
    }

    @Test
    fun aWallHasNoEdgesToJudge() {
        val wall = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GRAY) }
        assertNull(measureQuality(wall).sharpness)
        assertNull(measureQuality(wall).problem)
    }

    /** Rectangles of different grays, always the same. */
    private fun facade(): Bitmap {
        val random = Random(1)
        val bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.LTGRAY)
        repeat(300) {
            val x = random.nextInt(WIDTH).toFloat()
            val y = random.nextInt(HEIGHT).toFloat()
            val gray = random.nextInt(40, 230)
            canvas.drawRect(x, y, x + random.nextInt(10, 90), y + random.nextInt(10, 90), Paint().apply { color = Color.rgb(gray, gray, gray) })
        }
        return bitmap
    }

    private fun shaken(photo: Bitmap, x: Double, y: Double) = change(photo) { Imgproc.blur(it, it, Size(x, y)) }

    private fun scaled(photo: Bitmap, contrast: Double, brightness: Double) =
        change(photo) { Core.convertScaleAbs(it, it, contrast, brightness) }

    private fun change(photo: Bitmap, change: (Mat) -> Unit): Bitmap {
        val pixels = Mat()
        Utils.bitmapToMat(photo, pixels)
        change(pixels)
        return Bitmap.createBitmap(photo.width, photo.height, Bitmap.Config.ARGB_8888).also { Utils.matToBitmap(pixels, it) }
    }

    private companion object {
        const val WIDTH = 960
        const val HEIGHT = 720
    }
}
