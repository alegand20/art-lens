package it.artlens.mobile.nodes

import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.location.distanceM
import it.artlens.mobile.network.ApiException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

data class EdgeNode(val nodeId: String, val center: PointDto, val radiusM: Double, val url: HttpUrl)

/**
 * The edges to try, in this order.
 *
 * @property covering false when no node covers the position: then there is only the closest one.
 */
data class NodeChoice(val nodes: List<EdgeNode>, val covering: Boolean)

/** Which edges exist and which ones to use. The cloud advises, the app contacts the edges directly. */
class NodeDirectory(private val cloud: CloudApi, private val dao: NodeDao, private val now: () -> Duration) {
    private class Update(val position: PointDto, val time: Duration)

    private val lock = Mutex()
    private var known: List<EdgeNode>? = null

    /** Only in memory: the position of the user is never saved. */
    private var lastUpdate: Update? = null
    private val unreachableSince = mutableMapOf<String, Duration>()

    /**
     * Asks the cloud for the list, only if the last one is old, of another area or with a node that did not answer.
     *
     * @param force when the user asks for it.
     * @throws ApiException when the cloud does not answer: the saved list does not change and can be used.
     */
    suspend fun update(position: PointDto, force: Boolean = false) = lock.withLock {
        val last = lastUpdate
        val recent = last != null && now() - last.time < MAX_AGE && distanceM(last.position, position) < MAX_DISTANCE_M
        if (recent && !force) return@withLock
        if (force) unreachableSince.clear()
        val rows = cloud.nodes(position).toRows()
        dao.replace(rows)
        known = rows.toNodes()
        lastUpdate = Update(position, now())
    }

    /** From the last list, also a saved one. Nodes that did not answer in the last minute are tried after the others. */
    suspend fun around(position: PointDto): NodeChoice {
        val nodes = known()
        val covering = nodes.filter { distanceM(position, it.center) <= it.radiusM }
        if (covering.isEmpty()) return NodeChoice(listOfNotNull(nodes.minByOrNull { distanceM(position, it.center) }), covering = false)
        return NodeChoice(covering.sortedBy { isUnreachable(it) }, covering = true)
    }

    suspend fun find(nodeId: String): EdgeNode? = known().find { it.nodeId == nodeId }

    fun unreachable(node: EdgeNode) {
        unreachableSince[node.nodeId] = now()
        // Its address may have changed.
        lastUpdate = null
    }

    private fun isUnreachable(node: EdgeNode): Boolean = unreachableSince[node.nodeId]?.let { now() - it < UNREACHABLE_FOR } ?: false

    private suspend fun known(): List<EdgeNode> = known ?: dao.read().toNodes().also { known = it }

    /** PROVISIONAL values. */
    private companion object {
        val MAX_AGE = 10.minutes
        const val MAX_DISTANCE_M = 1_000.0
        val UNREACHABLE_FOR = 60.seconds
    }
}

/** A node with a wrong address is skipped: the others can still be used. */
private fun List<NodeDto>.toRows(): List<NodeEntity> = filter { it.enabled && it.baseUrl.toHttpUrlOrNull() != null }
    .distinctBy { it.nodeId }
    .mapIndexed { index, node -> NodeEntity(node.nodeId, index, node.center.lat, node.center.lon, node.radiusM, node.baseUrl) }

private fun List<NodeEntity>.toNodes(): List<EdgeNode> =
    mapNotNull { row -> row.baseUrl.toHttpUrlOrNull()?.let { EdgeNode(row.nodeId, PointDto(row.lat, row.lon), row.radiusM, it) } }
