package it.artlens.mobile.nearby

import it.artlens.mobile.catalog.ArtworkDto
import it.artlens.mobile.catalog.EdgeApi
import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.catalog.firstAnswer
import it.artlens.mobile.catalog.isMockNode
import it.artlens.mobile.location.SearchArea
import it.artlens.mobile.location.distanceM
import it.artlens.mobile.network.ApiException
import it.artlens.mobile.nodes.EdgeNode
import kotlin.math.ceil
import kotlin.math.max
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * @property cards from the closest one when they were downloaded, without references.
 * @property totalInRadius artworks that the edge has in the area, also the ones it did not send.
 */
data class MapCards(val cards: List<ArtworkDto>, val totalInRadius: Int, val isMock: Boolean)

/**
 * The artworks for the map, in a wider area than the ones for the photos. They are asked apart and are never compared with a
 * photo: a wide area may have more artworks than the edge sends, and then the phone could not decide alone any more.
 */
class MapCatalog(private val edge: (EdgeNode) -> EdgeApi, private val now: () -> Duration) {
    /** Only in memory: the position of the user is never saved. */
    private var downloadedFrom: PointDto? = null
    private var nextAttempt = Duration.ZERO

    fun isNeeded(center: PointDto): Boolean =
        now() >= nextAttempt && downloadedFrom.let { it == null || distanceM(it, center) > REFRESH_DISTANCE_M }

    /** The next download starts at once, for example because the edge is another one. */
    fun forget() {
        downloadedFrom = null
        nextAttempt = Duration.ZERO
    }

    /** @return null when no node gives a good answer: the map keeps what it has. */
    suspend fun download(nodes: List<EdgeNode>, area: SearchArea, onFailure: (EdgeNode, ApiException) -> Unit): MapCards? = try {
        val radiusM = ceil(max(area.radiusM, MAP_RADIUS_M)).toInt()
        val answer = nodes.firstAnswer(onFailure) { edge(it).nearbyArtworks(area.center, radiusM) }
        downloadedFrom = area.center
        MapCards(answer.artworks.map { it.copy(references = emptyList()) }, answer.totalInRadius, isMockNode(answer.nodeId))
    } catch (_: ApiException) {
        nextAttempt = now() + RETRY_AFTER
        null
    }

    companion object {
        /** PROVISIONAL, about half an hour on foot. */
        const val MAP_RADIUS_M = 2_000.0

        /** PROVISIONAL. The area is wide: a few steps do not change it. */
        const val REFRESH_DISTANCE_M = 500.0
        val RETRY_AFTER = 60.seconds
    }
}
