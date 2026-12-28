package it.artlens.mobile.location

import it.artlens.mobile.catalog.PointDto
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** SYNTHETIC positions and clock. */
class PositionTrackerTest {
    private var permission = LocationPermission.PRECISE
    private var enabled = true
    private var now = 0.seconds
    private val phone = MutableSharedFlow<PhonePosition>()
    private val source = object : LocationSource {
        override fun permission() = this@PositionTrackerTest.permission
        override fun isEnabled() = enabled
        override fun positions() = phone
    }
    private val tracker = PositionTracker(source, maxWait = 100.milliseconds) { now }

    @Test
    fun `without permission there is no position and no wait`() = runBlocking {
        permission = LocationPermission.NONE
        tracker.run()
        assertEquals(PositionStatus.NoPermission, tracker.status())
        assertNull(tracker.areaForShot())
    }

    @Test
    fun `position of the phone turned off`() = runBlocking {
        enabled = false
        assertEquals(PositionStatus.Off, tracker.status())
        assertNull(tracker.areaForShot())
    }

    @Test
    fun `the approximate position is not enough`() = following {
        permission = LocationPermission.APPROXIMATE
        phone.emit(position(accuracy = 2_000.0))
        yield()
        assertEquals(PositionStatus.Approximate, tracker.status())
        assertNull(tracker.areaForShot())
    }

    @Test
    fun `a good position gives the area at once`() = following {
        phone.emit(position(accuracy = 10.0))
        yield()
        assertTrue(tracker.status() is PositionStatus.Ready)
        assertEquals(310.0, tracker.areaForShot()!!.radiusM, 0.01)
    }

    @Test
    fun `an imprecise or old position is not used`() = following {
        phone.emit(position(accuracy = 150.0))
        yield()
        assertEquals(PositionStatus.Imprecise(150.0), tracker.status())
        assertNull(tracker.areaForShot())
        phone.emit(position(accuracy = 10.0))
        yield()
        now = 5.minutes
        assertTrue(tracker.status() is PositionStatus.Imprecise)
        assertNull(tracker.areaForShot())
    }

    @Test
    fun `the shot waits for a position that arrives soon`() = following {
        assertEquals(PositionStatus.Searching, tracker.status())
        val late = launch {
            delay(20)
            phone.emit(position(accuracy = 10.0))
        }
        assertEquals(310.0, tracker.areaForShot()!!.radiusM, 0.01)
        late.join()
    }

    @Test
    fun `the shot does not wait for ever`() = following { assertNull(tracker.areaForShot()) }

    @Test
    fun `a recent position is still good after turning the GPS off`() = following {
        phone.emit(position(accuracy = 10.0))
        yield()
        enabled = false
        now = 10.seconds
        assertTrue(tracker.status() is PositionStatus.Ready)
        now = 5.minutes
        assertEquals(PositionStatus.Off, tracker.status())
    }

    private fun following(test: suspend kotlinx.coroutines.CoroutineScope.() -> Unit) = runBlocking {
        val job: Job = launch { tracker.run() }
        phone.subscriptionCount.let { while (it.value == 0) yield() }
        test()
        job.cancel()
    }

    private fun position(accuracy: Double) =
        PhonePosition(PointDto(41.8902, 12.4922), accuracy, takenAt = now, simulated = false)
}
