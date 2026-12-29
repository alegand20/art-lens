package it.artlens.mobile.location

import android.content.Context
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import it.artlens.mobile.catalog.PointDto
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import java.time.Instant
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.nanoseconds

/** Android combines magnetometer, accelerometer and, when there is one, gyroscope. No permission is needed. */
class AndroidCompassSource(context: Context) : CompassSource {
    private val manager = context.getSystemService(SensorManager::class.java)

    /** The second one is for the phones without gyroscope. */
    private val sensor: Sensor? = manager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        ?: manager.getDefaultSensor(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR)

    override fun isAvailable(): Boolean = sensor != null

    override fun readings(): Flow<CompassReading> = callbackFlow {
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                trySend(event.toReading())
            }

            // Every value already has its accuracy.
            override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
        }
        manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
        awaitClose { manager.unregisterListener(listener) }
    }.conflate()
}

private fun SensorEvent.toReading(): CompassReading {
    val rotation = FloatArray(9)
    SensorManager.getRotationMatrixFromVector(rotation, values)
    return CompassReading(
        magneticDeg = cameraDirectionDeg(rotation),
        accuracyDeg = headingErrorDeg(values),
        reliable = accuracy >= SensorManager.SENSOR_STATUS_ACCURACY_LOW,
        takenAt = SystemClock.elapsedRealtimeNanos().nanoseconds,
    )
}

/** The fifth value is the error in radians, -1 when it is not known. Exactly 0 is not an error that a compass can have. */
internal fun headingErrorDeg(values: FloatArray): Double? =
    values.getOrNull(4)?.takeIf { it > 0 }?.let { (Math.toDegrees(it.toDouble()) * 10).roundToInt() / 10.0 }

/** From the model of the magnetic field inside Android. In Rome it is a few degrees. */
fun magneticDeclinationDeg(point: PointDto, time: Instant): Double =
    GeomagneticField(point.lat.toFloat(), point.lon.toFloat(), 0f, time.toEpochMilli()).declination.toDouble()
