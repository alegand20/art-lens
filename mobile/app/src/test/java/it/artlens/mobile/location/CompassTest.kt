package it.artlens.mobile.location

import it.artlens.mobile.catalog.ArtworkDto
import it.artlens.mobile.catalog.PointDto
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** SYNTHETIC sensors, positions and artworks. */
class CompassTest {
    private val center = PointDto(41.8902, 12.4922)

    @Test
    fun `the direction is the one of the camera, however the phone is held`() {
        for (direction in listOf(0.0, 90.0, 137.0, 225.0, 359.0)) {
            for (roll in listOf(0.0, 90.0, 180.0, 270.0)) {
                for (up in listOf(-40.0, 0.0, 30.0, 60.0)) {
                    assertEquals("direction $direction roll $roll up $up", direction, cameraDirectionDeg(phone(direction, up, roll))!!, 0.11)
                }
            }
        }
    }

    @Test
    fun `there is no direction when the camera points to the ground or to the sky`() {
        assertNull(cameraDirectionDeg(phone(90.0, up = -90.0, roll = 0.0)))
        assertNull(cameraDirectionDeg(phone(90.0, up = 85.0, roll = 0.0)))
    }

    @Test
    fun `the heading is from the geographic north and stays below 360`() {
        assertEquals(Heading(124.0, 10.0), CameraDirection(120.0, 10.0).toHeading(4.0))
        assertEquals(Heading(2.0, null), CameraDirection(358.0, null).toHeading(4.0))
        assertEquals(Heading(357.0, null), CameraDirection(1.0, null).toHeading(-4.0))
        assertEquals(0.0, CameraDirection(359.0, null).toHeading(0.98).degrees, 0.0)
    }

    @Test
    fun `bearing of the four directions`() {
        assertEquals(0.0, bearingDeg(center, north(100.0)), 0.1)
        assertEquals(180.0, bearingDeg(center, north(-100.0)), 0.1)
        assertEquals(90.0, bearingDeg(center, PointDto(center.lat, center.lon + 0.001)), 0.1)
        assertEquals(270.0, bearingDeg(center, PointDto(center.lat, center.lon - 0.001)), 0.1)
    }

    @Test
    fun `the direction orders the artworks and removes none`() {
        val front = artwork("front", north(100.0))
        val behind = artwork("behind", north(-80.0))
        val nowhere = artwork("nowhere", null)
        val all = listOf(nowhere, front, behind)
        assertEquals(listOf(behind, front, nowhere), all.towards(center, heading = null))
        assertEquals(listOf(front, behind, nowhere), all.towards(center, Heading(0.0, null)))
        assertEquals(listOf(behind, front, nowhere), all.towards(center, Heading(180.0, null)))
    }

    @Test
    fun `a much closer artwork stays first also behind the user`() {
        val front = artwork("front", north(200.0))
        val behind = artwork("behind", north(-50.0))
        assertEquals(listOf(behind, front), listOf(front, behind).towards(center, Heading(0.0, null)))
    }

    @Test
    fun `only a good and recent direction is used`() {
        assertEquals(CompassStatus.Ready(CameraDirection(120.0, 10.0)), status(reading()))
        assertEquals(CompassStatus.Ready(CameraDirection(120.0, null)), status(reading(accuracy = null)))
        assertEquals(CompassStatus.Unreliable, status(reading(reliable = false)))
        assertEquals(CompassStatus.Unreliable, status(reading(accuracy = 60.0)))
        assertEquals(CompassStatus.NotHorizontal, status(reading(direction = null)))
        assertEquals(CompassStatus.Waiting, status(reading(), after = 1_100))
        assertEquals(CompassStatus.Waiting, status(null))
        assertEquals(CompassStatus.Missing, status(null, available = false))
    }

    @Test
    fun `an unknown error is null`() {
        assertEquals(15.0, headingErrorDeg(floatArrayOf(0f, 0f, 0f, 1f, 0.2618f))!!, 0.01)
        assertNull(headingErrorDeg(floatArrayOf(0f, 0f, 0f, 1f, -1f)))
        assertNull(headingErrorDeg(floatArrayOf(0f, 0f, 0f, 1f, 0f)))
        assertNull(headingErrorDeg(floatArrayOf(0f, 0f, 0f)))
    }

    private fun reading(direction: Double? = 120.0, accuracy: Double? = 10.0, reliable: Boolean = true) =
        CompassReading(direction, accuracy, reliable, takenAt = 5.seconds)

    private fun status(reading: CompassReading?, after: Int = 100, available: Boolean = true): CompassStatus = runBlocking {
        val source = object : CompassSource {
            override fun isAvailable() = available
            override fun readings(): Flow<CompassReading> = if (reading == null) emptyFlow() else flowOf(reading)
        }
        CompassTracker(source) { 5.seconds + after.milliseconds }.also { it.run() }.status()
    }

    /** Matrix of a phone whose camera looks at [direction], [up] degrees above the horizon, turned by [roll] around the camera. */
    private fun phone(direction: Double, up: Double, roll: Double): FloatArray {
        val (d, u, r) = listOf(direction, up, roll).map(Math::toRadians)
        val camera = listOf(sin(d) * cos(u), cos(d) * cos(u), sin(u))
        val right = listOf(cos(d), -sin(d), 0.0)
        val top = listOf(-sin(d) * sin(u), -cos(d) * sin(u), cos(u))
        val x = right.zip(top) { a, b -> a * cos(r) + b * sin(r) }
        val y = right.zip(top) { a, b -> b * cos(r) - a * sin(r) }
        return FloatArray(9) { i -> listOf(x, y, camera.map { -it })[i % 3][i / 3].toFloat() }
    }

    private fun north(metres: Double) = PointDto(center.lat + metres / 111_195, center.lon)

    private fun artwork(id: String, location: PointDto?) = ArtworkDto(
        id, id, null, "monument", location, "verified", emptyList(), null, null, 1, emptyList(),
    )
}
