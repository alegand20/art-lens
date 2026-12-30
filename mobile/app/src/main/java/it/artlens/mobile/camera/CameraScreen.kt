package it.artlens.mobile.camera

import android.Manifest
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.util.Log
import android.view.Surface
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.camera.compose.CameraXViewfinder
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.SurfaceRequest
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import it.artlens.mobile.ActionButton
import it.artlens.mobile.R
import it.artlens.mobile.location.CameraDirection
import it.artlens.mobile.openAppSettings
import it.artlens.mobile.recognition.CaptureMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** @property direction where the camera pointed when the user pressed the button, null when it is not known. */
class Shot(val photo: ByteArray, val mode: CaptureMode, val direction: CameraDirection?)

/**
 * Asks for the permission, then shows the camera. The gallery stays available without permission.
 *
 * @param ready false when a photo could not be analyzed now.
 * @param onGallery called only with at least one photo.
 */
@Composable
fun CameraScreen(
    ready: Boolean,
    direction: () -> CameraDirection?,
    onPhoto: (Shot) -> Unit,
    onGallery: (List<Uri>) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(context.hasCameraPermission()) }
    var denied by remember { mutableStateOf(false) }
    val request = rememberLauncherForActivityResult(RequestPermission()) {
        granted = it
        denied = !it
    }
    LaunchedEffect(Unit) { if (!granted) request.launch(Manifest.permission.CAMERA) }
    // The user can change the permission in the settings and come back.
    LifecycleResumeEffect(Unit) {
        granted = context.hasCameraPermission()
        onPauseOrDispose { }
    }
    BackHandler(onBack = onClose)

    val picker = rememberLauncherForActivityResult(PickMultipleVisualMedia()) { if (it.isNotEmpty()) onGallery(it) }
    val openGallery = { picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }

    if (granted) {
        CameraContent(ready, direction, onPhoto, openGallery, onClose)
    } else if (denied) {
        PermissionDenied(ready, openGallery, onClose)
    }
}

@Composable
private fun CameraContent(
    ready: Boolean,
    direction: () -> CameraDirection?,
    onPhoto: (Shot) -> Unit,
    onGallery: () -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val camera = remember { PhotoCapture(context.applicationContext) }
    val surfaceRequest by camera.surfaceRequest.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var taking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }
    // On every time the camera is opened: most photos are taken in front of the artwork.
    var live by rememberSaveable { mutableStateOf(true) }

    LaunchedEffect(owner) {
        try {
            camera.run(owner)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Cannot start the camera", e)
            error = R.string.camera_not_starting
        }
    }

    val shoot: () -> Unit = {
        taking = true
        error = null
        // Before the photo is ready the user has already lowered the phone.
        val pointed = direction()
        scope.launch {
            try {
                onPhoto(Shot(camera.takePhoto(), if (live) CaptureMode.ON_SITE else CaptureMode.IMAGE_ONLY, pointed))
            } catch (e: ImageCaptureException) {
                Log.e(TAG, "Photo failed", e)
                error = R.string.camera_shot_failed
            } finally {
                taking = false
            }
        }
    }
    val canShoot = ready && surfaceRequest != null && !taking

    // Like the camera of the phone: the screen never turns, only the buttons do.
    KeepPortrait()
    val rotation by camera.rotation.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()) {
        IconButton(onClose) { Icon(painterResource(R.drawable.close), stringResource(R.string.cancel), tint = Color.White) }
        Viewfinder(surfaceRequest, Modifier.weight(1f).fillMaxWidth())
        error?.let { Text(stringResource(it), Modifier.padding(16.dp), color = Color.White) }
        Row(Modifier.fillMaxWidth()) {
            Upright(rotation) {
                OutlinedButton(
                    onGallery,
                    Modifier.fillMaxWidth().height(BUTTON_HEIGHT),
                    enabled = ready && !taking,
                    contentPadding = BUTTON_PADDING,
                ) { ButtonText(stringResource(R.string.camera_gallery), Color.White) }
            }
            Upright(rotation) {
                Button(
                    shoot,
                    Modifier.fillMaxWidth().height(BUTTON_HEIGHT),
                    enabled = canShoot,
                    contentPadding = BUTTON_PADDING,
                ) { ButtonText(stringResource(if (taking) R.string.camera_shooting else R.string.camera_shoot)) }
            }
            Upright(rotation) { LiveSwitch(live) { live = it } }
        }
    }
}

@Composable
private fun KeepPortrait() {
    val activity = LocalActivity.current ?: return
    DisposableEffect(activity) {
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        onDispose {
            // Android may recreate the activity when it turns: the new one must stay portrait too. For the same reason
            // the value to restore cannot be read above: the new activity would read the portrait of the old one.
            if (!activity.isChangingConfigurations) {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
    }
}

/** Turns [content] so that it can be read however the phone is held. The square has room for every position. */
@Composable
private fun RowScope.Upright(rotation: Int, content: @Composable () -> Unit) {
    val degrees = when (rotation) {
        Surface.ROTATION_90 -> 90f
        Surface.ROTATION_180 -> 180f
        Surface.ROTATION_270 -> -90f
        else -> 0f
    }
    Box(Modifier.weight(1f).aspectRatio(1f).padding(4.dp).rotate(degrees), contentAlignment = Alignment.Center) { content() }
}

/** Off for the photo of a book or of a screen, which goes straight to the edge. */
@Composable
private fun LiveSwitch(live: Boolean, onChange: (Boolean) -> Unit) = Column(
    Modifier.toggleable(live, role = Role.Switch, onValueChange = onChange),
    horizontalAlignment = Alignment.CenterHorizontally,
) {
    ButtonText(stringResource(R.string.camera_live), Color.White)
    Switch(live, onCheckedChange = null)
}

/** Always on one line, also with the large text of the phone settings. */
@Composable
private fun ButtonText(text: String, color: Color = Color.Unspecified) =
    Text(text, color = color, maxLines = 1, softWrap = false, style = MaterialTheme.typography.titleMedium)

/** Fit and not crop: the preview shows exactly what ends up in the photo. */
@Composable
private fun Viewfinder(request: SurfaceRequest?, modifier: Modifier) = Box(modifier) {
    request?.let { CameraXViewfinder(it, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
}

@Composable
private fun PermissionDenied(ready: Boolean, onGallery: () -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        Text(stringResource(R.string.camera_no_permission))
        ActionButton(stringResource(R.string.open_settings), { context.openAppSettings() }, main = true)
        ActionButton(stringResource(R.string.camera_choose_photo), onGallery, enabled = ready)
        ActionButton(stringResource(R.string.back), onClose)
    }
}

private fun Context.hasCameraPermission(): Boolean =
    ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

private val BUTTON_HEIGHT = 56.dp
private val BUTTON_PADDING = PaddingValues(horizontal = 8.dp)
private const val TAG = "Camera"
