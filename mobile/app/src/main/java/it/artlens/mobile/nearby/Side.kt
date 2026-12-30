package it.artlens.mobile.nearby

import it.artlens.mobile.catalog.ArtworkDto
import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.location.Heading
import it.artlens.mobile.location.bearingDeg
import it.artlens.mobile.location.distanceM
import it.artlens.mobile.location.towards

/** Where an artwork is for a user who holds the phone in front. Wide quarters: near a monument the compass can be very wrong. */
enum class Side { FRONT, RIGHT, BEHIND, LEFT }

/** @param bearingDeg direction of the artwork, from the same north as [heading]. */
fun sideOf(bearingDeg: Double, heading: Heading): Side = when ((bearingDeg - heading.degrees).mod(360.0)) {
    in 45.0..<135.0 -> Side.RIGHT
    in 135.0..<225.0 -> Side.BEHIND
    in 225.0..<315.0 -> Side.LEFT
    else -> Side.FRONT
}

/** The artworks seen from [center], in the order of [towards]. The ones without a position are never nearby. */
fun List<ArtworkDto>.around(center: PointDto, heading: Heading?): List<NearbyArtwork> = towards(center, heading).mapNotNull { card ->
    val point = card.location ?: return@mapNotNull null
    val distance = distanceM(center, point)
    val bearing = if (distance < ON_THE_SPOT_M) null else bearingDeg(center, point)
    NearbyArtwork(card, distance, bearing, side = if (bearing == null || heading == null) null else sideOf(bearing, heading))
}

/** So close that the error of the position is bigger than the distance. */
internal const val ON_THE_SPOT_M = 10.0
