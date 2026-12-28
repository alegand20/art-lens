package it.artlens.mobile.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.IntentSender
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.location.LocationCompat
import androidx.core.location.LocationManagerCompat
import com.google.android.gms.common.api.ResolvableApiException
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.LocationSettingsRequest
import com.google.android.gms.location.Priority
import it.artlens.mobile.catalog.PointDto
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlin.time.Duration.Companion.nanoseconds

/** Position of the Google services, which combine GPS, Wi-Fi and mobile network. */
class GoogleLocationSource(private val context: Context) : LocationSource {

    override fun permission(): LocationPermission = when {
        isGranted(Manifest.permission.ACCESS_FINE_LOCATION) -> LocationPermission.PRECISE
        isGranted(Manifest.permission.ACCESS_COARSE_LOCATION) -> LocationPermission.APPROXIMATE
        else -> LocationPermission.NONE
    }

    override fun isEnabled(): Boolean =
        LocationManagerCompat.isLocationEnabled(context.getSystemService(LocationManager::class.java))

    @SuppressLint("MissingPermission") // Checked by PositionTracker.
    override fun positions(): Flow<PhonePosition> = callbackFlow {
        val client = LocationServices.getFusedLocationProviderClient(context)
        val callback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                result.lastLocation?.let { trySend(it.toPhonePosition()) }
            }
        }
        client.requestLocationUpdates(REQUEST, callback, Looper.getMainLooper())
            .addOnFailureListener { Log.e(TAG, "Cannot follow the position", it) }
        awaitClose { client.removeLocationUpdates(callback) }
    }

    private fun isGranted(permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}

private fun Location.toPhonePosition() = PhonePosition(
    point = PointDto(latitude, longitude),
    accuracyM = if (hasAccuracy()) accuracy.toDouble() else Double.POSITIVE_INFINITY,
    takenAt = elapsedRealtimeNanos.nanoseconds,
    simulated = LocationCompat.isMock(this),
)

/** Asks Android for the window that turns the position on. @param onUnavailable the user must use the settings. */
fun askToTurnLocationOn(context: Context, onWindow: (IntentSender) -> Unit, onUnavailable: () -> Unit) {
    val request = LocationSettingsRequest.Builder().addLocationRequest(REQUEST).build()
    LocationServices.getSettingsClient(context).checkLocationSettings(request).addOnFailureListener {
        if (it is ResolvableApiException) onWindow(it.resolution.intentSender) else onUnavailable()
    }
}

private val REQUEST = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 5_000).setMinUpdateIntervalMillis(1_000).build()
private const val TAG = "Location"
