package it.artlens.mobile.benchmark.orb

import android.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.opencv.android.OpenCVLoader
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfByte
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc
import java.io.File
import kotlin.random.Random

/** Runs the real OpenCV pipeline on SYNTHETIC images: it checks the code, not the accuracy on artworks. */
@RunWith(AndroidJUnit4::class)
class OrbPipelineTest {
    private val matcher = OrbMatcher()

    @Before
    fun loadOpenCv() = assertTrue(OpenCVLoader.initLocal())

    @Test
    fun sameSceneFromAnotherAngleHasManyInliers() {
        val scene = syntheticScene(seed = 1)
        val result = matcher.match(features(changeViewpoint(scene)), features(scene))
        assertTrue("$result", result.inliers >= 50)
    }

    @Test
    fun differentScenesHaveFewInliers() {
        val result = matcher.match(features(syntheticScene(seed = 1)), features(syntheticScene(seed = 2)))
        assertTrue("$result", result.inliers < 15)
    }

    @Test
    fun imageWithoutDetailsGivesNoFeaturesAndNoMatch() {
        val flat = features(Mat(600, 800, CvType.CV_8U, Scalar(128.0)))
        assertEquals(0, flat.count)
        assertEquals(MatchResult(0, 0), matcher.match(flat, features(syntheticScene(seed = 1))))
    }

    @Test
    fun largeImageIsReducedKeepingProportions() {
        val features = features(syntheticScene(seed = 1, width = 1600, height = 1200))
        assertEquals(800 to 600, features.width to features.height)
        assertTrue(features.count in 1..500)
    }

    @Test
    fun smallImageIsNeverEnlarged() {
        val features = features(syntheticScene(seed = 1, width = 400, height = 300))
        assertEquals(400 to 300, features.width to features.height)
    }

    @Test
    fun exifRotationIsApplied() {
        val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val file = File.createTempFile("exif", ".jpg", cache)
        try {
            file.writeBytes(encode(syntheticScene(seed = 1, width = 400, height = 300)))
            ExifInterface(file.path).apply {
                setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
                saveAttributes()
            }
            val gray = ImagePreprocessor.preprocess(file.readBytes())
            assertEquals(300 to 400, gray.cols() to gray.rows())
        } finally {
            file.delete()
        }
    }

    private fun features(image: Mat): OrbFeatures {
        val gray = ImagePreprocessor.preprocess(encode(image))
        return OrbExtractor.extract(gray).also { gray.release() }
    }

    private fun encode(image: Mat): ByteArray =
        MatOfByte().also { assertTrue(Imgcodecs.imencode(".jpg", image, it)) }.toArray()

    private fun syntheticScene(seed: Int, width: Int = 800, height: Int = 600): Mat {
        val random = Random(seed)
        val scene = Mat(height, width, CvType.CV_8U, Scalar(128.0))
        repeat(250) {
            val x = random.nextInt(width)
            val y = random.nextInt(height)
            val corner = Point((x + random.nextInt(8, 80)).toDouble(), (y + random.nextInt(8, 80)).toDouble())
            Imgproc.rectangle(scene, Point(x.toDouble(), y.toDouble()), corner, Scalar(random.nextDouble(256.0)), -1)
        }
        return scene
    }

    private fun changeViewpoint(scene: Mat): Mat {
        val w = scene.cols().toDouble()
        val h = scene.rows().toDouble()
        val before = MatOfPoint2f(Point(0.0, 0.0), Point(w, 0.0), Point(w, h), Point(0.0, h))
        val after = MatOfPoint2f(Point(60.0, 40.0), Point(w - 30, 10.0), Point(w - 70, h - 20), Point(20.0, h - 60))
        val warped = Mat()
        Imgproc.warpPerspective(scene, warped, Imgproc.getPerspectiveTransform(before, after), Size(w, h))
        return warped
    }
}
