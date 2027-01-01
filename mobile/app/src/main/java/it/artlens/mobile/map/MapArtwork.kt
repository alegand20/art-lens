package it.artlens.mobile.map

import it.artlens.mobile.catalog.ArtworkCardDto
import it.artlens.mobile.catalog.ArtworkDto
import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.history.HistoryItem
import it.artlens.mobile.history.confirmed
import it.artlens.mobile.history.seenLive

/**
 * A sign on the map and on the radar.
 *
 * @property id of the artwork, or of the stop of an itinerary.
 * @property found false for something still to discover.
 * @property number place in the order of an itinerary, null when there is no order.
 */
data class MapPlace(val id: String, val name: String, val location: PointDto, val found: Boolean, val number: Int? = null)

/** @property found false for an artwork still to discover. */
data class MapArtwork(val card: ArtworkCardDto, val location: PointDto, val found: Boolean) {
    val place = MapPlace(card.artworkId, card.name, location, found)
}

/**
 * Artworks that the user has found: recognized while the user was in front of them. A picture of a book and a "Forse è…" do
 * not count. The closeness of the user proves nothing, so it is never read here.
 *
 * @param fakePosition true while the invented position is on: then also what was recognized with it counts, to try the map
 * indoors.
 * @param mockData true while the app says that its data are invented: only then the invented entries count.
 */
fun List<HistoryItem>.foundArtworks(fakePosition: Boolean, mockData: Boolean): List<ArtworkCardDto> =
    filter { it.entry.confirmed && (it.entry.seenLive || fakePosition && it.simulatedPosition) && (mockData || !it.mock) }
        .map { it.entry.artwork }
        .distinctBy { it.artworkId }

/**
 * The known artworks, then the found ones that the edge did not send, for example because they are far from here.
 *
 * @param shown the one that the user is looking at, which may be none of them. It is the first: its name must be visible.
 */
fun mapArtworks(known: List<ArtworkDto>, found: List<ArtworkCardDto>, shown: ArtworkCardDto? = null): List<MapArtwork> {
    val foundIds = found.mapTo(HashSet()) { it.artworkId }
    return (listOfNotNull(shown) + known.map { it.toCard() } + found).distinctBy { it.artworkId }.mapNotNull { card ->
        card.location?.let { MapArtwork(card, it, found = card.artworkId in foundIds) }
    }
}
