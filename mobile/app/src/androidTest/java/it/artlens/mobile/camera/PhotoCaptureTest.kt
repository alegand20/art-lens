package it.artlens.mobile.camera

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.SurfaceTexture
import android.media.ExifInterface
import android.view.Surface
import androidx.activity.ComponentActivity
import androidx.camera.core.SurfaceRequest
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import it.artlens.mobile.MainActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Takes a real photo, so it runs only on the emulator, whose camera shows a virtual room: on a phone it would
 * photograph whatever is around it.
 */
@RunWith(AndroidJUnit4::class)
class PhotoCaptureTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test
    fun aPhotoIsAnUprightJpegOfTheExpectedSizeAndLeavesNoFile() {
        assumeTrue("Only on the emulator", android.os.Build.HARDWARE == "ranchu")
        assumeTrue(context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY))
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.CAMERA)
        val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent) as ComponentActivity
        val filesBefore = temporaryFiles()

        val photo = runBlocking(Dispatchers.Main) {
            val camera = PhotoCapture(context)
            val running = launch { camera.run(activity) }
            withTimeout(20_000) {
                camera.surfaceRequest.filterNotNull().first().drawNowhere()
                camera.takePhoto()
            }.also { running.cancel() }
        }

        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(photo, 0, photo.size, size)
        val exif = ExifInterface(photo.inputStream())
        val sideways = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, 0) in
            listOf(ExifInterface.ORIENTATION_ROTATE_90, ExifInterface.ORIENTATION_ROTATE_270)
        val upright = if (sideways) size.outHeight to size.outWidth else size.outWidth to size.outHeight

        assertEquals("image/jpeg", size.outMimeType)
        assertTrue("portrait expected, got $upright", upright.second > upright.first)
        assertEquals("4:3 expected, got $upright", 4 / 3.0, upright.second / upright.first.toDouble(), 0.02)
        assertTrue("long side ${upright.second}", upright.second in 1280..2560)
        assertEquals("no position in the photo", null, exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE))
        assertEquals("temporary files left", filesBefore, temporaryFiles())
    }

    /** The camera takes no photo until the preview has a surface, which on the real screen comes from the viewfinder. */
    private fun SurfaceRequest.drawNowhere() {
        val texture = SurfaceTexture(false).apply { setDefaultBufferSize(resolution.width, resolution.height) }
        val surface = Surface(texture)
        provideSurface(surface, Runnable::run) {
            surface.release()
            texture.release()
        }
    }

    private fun temporaryFiles() = context.cacheDir.walk().filter { it.isFile && it.name.startsWith("CameraX") }.toSet()
}
