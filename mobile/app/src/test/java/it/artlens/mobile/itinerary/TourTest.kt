package it.artlens.mobile.itinerary

import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.location.distanceM
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** The method is fast because it does not try every order: here every order is tried, to see that it misses nothing. */
class TourTest {
    private val start = PointDto(lat = 41.8900, lon = 12.4920)

    @Test
    fun `it is as short as the best of all the orders`() {
        val random = Random(seed = 1)
        for (size in 1..7) for (returns in listOf(true, false)) repeat(5) {
            val places = List(size) { randomPlace(random) }
            val tour = shortestTour(start, places, returns)
            assertEquals("every place once", places.indices.toList(), tour.order.sorted())
            assertEquals("the length is the one of the order", length(places, tour.order, returns), tour.lengthM, 0.01)
            assertEquals("$size places", orders(size).minOf { length(places, it, returns) }, tour.lengthM, 0.01)
        }
    }

    @Test
    fun `going every time to the closest place would be longer`() {
        // On the same street, metres to the east. From 0 the closest is 100, then 300, then back to -120.
        val places = listOf(east(100), east(300), east(-120))
        assertEquals(720.0, length(places, listOf(0, 1, 2), returns = false), 1.0)
        val tour = shortestTour(start, places, returns = false)
        assertEquals(listOf(2, 0, 1), tour.order)
        assertEquals(540.0, tour.lengthM, 1.0)
    }

    @Test
    fun `the way back is part of the length`() {
        val places = listOf(east(300), east(-100))
        assertEquals(500.0, shortestTour(start, places, returns = false).lengthM, 1.0)
        assertEquals(800.0, shortestTour(start, places, returns = true).lengthM, 1.0)
    }

    @Test
    fun `with the return the closest end is the first`() {
        val random = Random(seed = 2)
        repeat(20) {
            val places = List(6) { randomPlace(random) }
            val order = shortestTour(start, places, returns = true).order
            assertTrue(distanceM(start, places[order.first()]) <= distanceM(start, places[order.last()]))
        }
    }

    @Test
    fun `from one to ten places, also in the same point`() {
        assertEquals(0.0, shortestTour(start, List(10) { start }, returns = true).lengthM, 0.0)
        assertThrows(IllegalArgumentException::class.java) { shortestTour(start, emptyList(), returns = true) }
        assertThrows(IllegalArgumentException::class.java) { shortestTour(start, List(11) { start }, returns = true) }
    }

    private fun length(places: List<PointDto>, order: List<Int>, returns: Boolean): Double {
        val way = listOf(start) + order.map { places[it] } + listOfNotNull(start.takeIf { returns })
        return way.zipWithNext { a, b -> distanceM(a, b) }.sum()
    }

    private fun orders(size: Int): List<List<Int>> =
        (0 until size).fold(listOf(emptyList())) { orders, _ -> orders.flatMap { order -> (0 until size).filter { it !in order }.map { order + it } } }

    private fun east(meters: Int) = PointDto(start.lat, start.lon + meters / 82_776.0)

    private fun randomPlace(random: Random) = PointDto(41.88 + random.nextDouble() * 0.03, 12.47 + random.nextDouble() * 0.04)
}
