package it.artlens.mobile.itinerary

import it.artlens.mobile.catalog.ArtworkCardDto
import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.catalog.WebImageDto
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Answer of `GET /v1/itineraries`, API contract 1.4. Only the fields that the app uses. */
@Serializable
data class ItineraryListDto(val itineraries: List<ItinerarySummaryDto>)

/** A set of artworks to visit, the same for everybody. It is not a route: the app orders the stops for this user. */
@Serializable
data class ItinerarySummaryDto(
    @SerialName("itinerary_id") val itineraryId: String,
    /** In Italian, like the names of the artworks. */
    val title: String,
    /** Only to be shown next to the title. */
    @SerialName("area_name") val areaName: String,
    /** Middle of the stops. */
    val center: PointDto,
    val image: WebImageDto?,
    @SerialName("stop_count") val stopCount: Int,
    @SerialName("artwork_count") val artworkCount: Int,
)

/** Answer of `GET /v1/itineraries/{itinerary_id}`, with everything that is needed without network. */
@Serializable
data class ItineraryDto(
    @SerialName("itinerary_id") val itineraryId: String,
    val title: String,
    @SerialName("area_name") val areaName: String,
    /** Their order has no meaning. */
    val stops: List<StopDto>,
)

/** A place to visit: the artwork itself, or the church or the museum where the artworks are. */
@Serializable
data class StopDto(
    @SerialName("stop_id") val stopId: String,
    val name: String,
    val location: PointDto,
    val artworks: List<ArtworkCardDto>,
) {
    /** The stop is the artwork itself: a second name would be a repetition. The contract gives no meaning to [stopId]. */
    val isOneArtwork: Boolean get() = artworks.singleOrNull()?.name == name
}
