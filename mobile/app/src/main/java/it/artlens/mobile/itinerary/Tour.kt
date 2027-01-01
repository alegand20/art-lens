package it.artlens.mobile.itinerary

import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.location.distanceM

/**
 * @property order positions in the list of the places, the first one to visit first.
 * @property lengthM in a straight line: on foot it is longer.
 */
data class Tour(val order: List<Int>, val lengthM: Double)

/**
 * The shortest tour of all, not "every time the closest one", which can be much longer. Method of Held and Karp: for every
 * group of places and for each place where the group can end, only the shortest way is kept. With 10 places they are about
 * 100,000 steps, instead of the 3.6 million orders to try.
 *
 * @param returns true to go back to the start at the end.
 */
fun shortestTour(start: PointDto, places: List<PointDto>, returns: Boolean): Tour {
    require(places.size in 1..MAX_STOPS) { "Wrong number of places: ${places.size}" }
    val all = places.indices
    val fromStart = all.map { distanceM(start, places[it]) }
    val between = all.map { a -> all.map { b -> distanceM(places[a], places[b]) } }
    // A group is a number: its bit i is 1 when it contains the place i.
    val groups = 1 shl places.size
    val shortest = Array(groups) { DoubleArray(places.size) { Double.POSITIVE_INFINITY } }
    val previous = Array(groups) { IntArray(places.size) }
    for (first in all) shortest[1 shl first][first] = fromStart[first]
    for (group in 1 until groups) {
        for (last in all.filter { it in group }) {
            for (next in all.filter { it !in group }) {
                val length = shortest[group][last] + between[last][next]
                val larger = group or (1 shl next)
                if (length < shortest[larger][next]) {
                    shortest[larger][next] = length
                    previous[larger][next] = last
                }
            }
        }
    }

    var group = groups - 1
    val wayBack = { last: Int -> if (returns) fromStart[last] else 0.0 }
    var last = all.minBy { shortest[group][it] + wayBack(it) }
    val lengthM = shortest[group][last] + wayBack(last)
    val order = ArrayDeque<Int>()
    repeat(places.size) {
        order.addFirst(last)
        val before = previous[group][last]
        group -= 1 shl last
        last = before
    }
    // With the return it is as long in both directions: the closest end is the first.
    val turned = returns && fromStart[order.last()] < fromStart[order.first()]
    return Tour(if (turned) order.reversed() else order.toList(), lengthM)
}

private operator fun Int.contains(place: Int) = this and (1 shl place) != 0
