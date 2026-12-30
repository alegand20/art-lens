package it.artlens.mobile.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import it.artlens.mobile.catalog.PointDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The radar has no streets: a wrong direction or distance would not be noticed. */
class RadarLayoutTest {
    private val user = PointDto(lat = 41.8900, lon = 12.4920)
    private val circle = RadarCircle(center = Offset(500f, 500f), radius = 300f)

    // About 150 m from the user.
    private val north = PointDto(lat = 41.8900 + 150 / 111_195.0, lon = 12.4920)
    private val east = PointDto(lat = 41.8900, lon = 12.4920 + 150 / 82_776.0)

    @Test
    fun `without a direction the north is up`() {
        assertPlace(500f, 350f, north, topDeg = 0f)
        assertPlace(650f, 500f, east, topDeg = 0f)
        assertEquals(Offset(500f, 200f), circle.northAt(0f))
    }

    @Test
    fun `what is in front of the camera is up`() {
        assertPlace(500f, 350f, east, topDeg = 90f)
        assertPlace(350f, 500f, north, topDeg = 90f)
        assertNear(Offset(200f, 500f), circle.northAt(90f))
    }

    @Test
    fun `an artwork closer than the error of the position is in the middle`() {
        val here = PointDto(lat = 41.8900 + 9 / 111_195.0, lon = 12.4920)
        assertEquals(circle.center, circle.placeOf(here, user, topDeg = 0f, rangeM = 300))
    }

    @Test
    fun `the range arrives to the farthest artwork, and its rings are round numbers`() {
        val ranges = listOf(0.0, 107.0, 151.0, 300.0, 301.0, 601.0, 1_600.0, 3_001.0, 9_000.0, 470_000.0).map(::radarRangeM)
        assertEquals(listOf(150, 150, 300, 300, 600, 1_500, 3_000, 6_000, 15_000, 600_000), ranges)
        assertEquals("the other side of the world", 30_000_000, radarRangeM(20_000_000.0))
    }

    @Test
    fun `the radar turns the shorter way`() {
        assertEquals(20f, shortestTurn(350f, 10f), 0.01f)
        assertEquals(-20f, shortestTurn(10f, 350f), 0.01f)
        assertEquals("after some turns", 20f, shortestTurn(710f, 10f), 0.01f)
        assertEquals(0f, shortestTurn(90f, 90f), 0.01f)
    }

    @Test
    fun `the circle leaves the room for the pins above and for the borders`() {
        assertEquals(RadarCircle(Offset(200f, 420f), 180f), radarCircle(Size(400f, 800f), above = 60f, margin = 20f))
        assertEquals(RadarCircle(Offset(400f, 220f), 160f), radarCircle(Size(800f, 400f), above = 60f, margin = 20f))
        assertEquals("no room at all", 0f, radarCircle(Size(30f, 10f), above = 60f, margin = 20f).radius)
    }

    @Test
    fun `a name goes where it covers nothing`() {
        val area = Rect(0f, 0f, 400f, 400f)
        val name = Size(100f, 20f)
        fun room(pin: Rect, vararg taken: Rect) = roomForName(pin, name, area, taken.toList(), gap = 4f)

        val middle = Rect(190f, 170f, 210f, 200f)
        val right = Rect(Offset(214f, 175f), name)
        val left = Rect(Offset(86f, 175f), name)
        assertEquals(right, room(middle))
        assertEquals("the right is taken", left, room(middle, right))
        assertEquals("both sides are taken", Rect(Offset(150f, 204f), name), room(middle, right, left))
        assertEquals("the border is close", Rect(Offset(246f, 175f), name), room(Rect(350f, 170f, 370f, 200f)))
        assertNull(room(middle, area))
    }

    private fun assertPlace(x: Float, y: Float, place: PointDto, topDeg: Float) =
        assertNear(Offset(x, y), circle.placeOf(place, user, topDeg, rangeM = 300))

    private fun assertNear(expected: Offset, found: Offset) = assertEquals("$expected but was $found", 0f, (expected - found).getDistance(), 1.5f)
}
