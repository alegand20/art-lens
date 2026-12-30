package it.artlens.mobile.camera

import android.content.Context
import android.util.Size
import android.view.OrientationEventListener
import android.view.Surface
import androidx.camera.core.AspectRatio
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs

/**
 * Back camera: preview and photos.
 *
 * Photos are only returned in memory, never saved in the gallery. CameraX uses a temporary file in the private
 * folder of the app and deletes it before [takePhoto] returns.
 */
class PhotoCapture(private val context: Context) {
    private val _surfaceRequest = MutableStateFlow<SurfaceRequest?>(null)

    /** What the preview must show, null while the camera is starting. */
    val surfaceRequest: StateFlow<SurfaceRequest?> = _surfaceRequest.asStateFlow()

    private val _rotation = MutableStateFlow(Surface.ROTATION_0)

    /** How the phone is held, as a `Surface.ROTATION_*`, also when the screen does not turn. */
    val rotation: StateFlow<Int> = _rotation.asStateFlow()

    private val preview = Preview.Builder()
        .setResolutionSelector(selector(PHOTO_SIZE))
        .build()
        .apply { setSurfaceProvider { _surfaceRequest.value = it } }

    private val imageCapture = ImageCapture.Builder()
        .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
        .setResolutionSelector(selector(PHOTO_SIZE))
        .build()

    /** Keeps the camera on until the coroutine is cancelled. Main thread, camera permission already granted. */
    suspend fun run(owner: LifecycleOwner) {
        val provider = ProcessCameraProvider.awaitInstance(context)
        val orientation = PhoneOrientation(context) { degrees ->
            _rotation.value = surfaceRotation(degrees, _rotation.value)
            imageCapture.targetRotation = _rotation.value
        }
        try {
            provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, imageCapture)
            orientation.enable()
            awaitCancellation()
        } finally {
            orientation.disable()
            provider.unbind(preview, imageCapture)
            _surfaceRequest.value = null
        }
    }

    /** JPEG with the EXIF orientation. @throws ImageCaptureException when the camera fails or is off. */
    suspend fun takePhoto(): ByteArray = suspendCancellableCoroutine { continuation ->
        val output = ByteArrayOutputStream()
        imageCapture.takePicture(
            ImageCapture.OutputFileOptions.Builder(output).build(),
            Dispatchers.IO.asExecutor(),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(results: ImageCapture.OutputFileResults) =
                    continuation.resume(output.toByteArray())

                override fun onError(exception: ImageCaptureException) = continuation.resumeWithException(exception)
            },
        )
    }

    private companion object {
        /**
         * PROVISIONAL, to be agreed with edge and cloud, which will receive the same photo. Far more than the 224 px
         * of the model on the phone, and much less to open and send than the full sensor.
         */
        val PHOTO_SIZE = Size(1920, 1440)

        fun selector(size: Size): ResolutionSelector = ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy(AspectRatio.RATIO_4_3, AspectRatioStrategy.FALLBACK_RULE_AUTO))
            .setResolutionStrategy(
                ResolutionStrategy(size, ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER),
            )
            .build()
    }
}

/** Follows how the phone is held, also when the rotation of the screen is locked. */
private class PhoneOrientation(context: Context, private val onChange: (degrees: Int) -> Unit) :
    OrientationEventListener(context) {

    override fun onOrientationChanged(degrees: Int) {
        // Unknown when the phone lies flat: the last rotation stays.
        if (degrees != ORIENTATION_UNKNOWN) onChange(degrees)
    }
}

/**
 * @param degrees clockwise rotation of the phone from its natural position, 0..359.
 * @param current rotation in use. It changes only after 60 degrees, so that it does not jump near 45.
 */
internal fun surfaceRotation(degrees: Int, current: Int): Int {
    val center = when (current) {
        Surface.ROTATION_270 -> 90
        Surface.ROTATION_180 -> 180
        Surface.ROTATION_90 -> 270
        else -> 0
    }
    val turned = abs(degrees - center).let { minOf(it, 360 - it) }
    if (turned <= 60) return current
    return when (degrees) {
        in 45 until 135 -> Surface.ROTATION_270
        in 135 until 225 -> Surface.ROTATION_180
        in 225 until 315 -> Surface.ROTATION_90
        else -> Surface.ROTATION_0
    }
}
