package it.artlens.mobile.nearby

import android.app.Application
import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.room.Room
import it.artlens.mobile.catalog.ArtworkDto
import it.artlens.mobile.catalog.CatalogDatabase
import it.artlens.mobile.catalog.CatalogRepository
import it.artlens.mobile.catalog.EdgeApi
import it.artlens.mobile.catalog.LocalCatalog
import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.location.AndroidCompassSource
import it.artlens.mobile.location.CameraDirection
import it.artlens.mobile.location.CompassStatus
import it.artlens.mobile.location.CompassTracker
import it.artlens.mobile.location.GoogleLocationSource
import it.artlens.mobile.location.Heading
import it.artlens.mobile.location.PositionStatus
import it.artlens.mobile.location.PositionTracker
import it.artlens.mobile.location.SearchArea
import it.artlens.mobile.location.magneticDeclinationDeg
import it.artlens.mobile.location.needsNewCatalog
import it.artlens.mobile.location.within
import it.artlens.mobile.network.ApiException
import it.artlens.mobile.nodes.CloudApi
import it.artlens.mobile.nodes.EdgeNode
import it.artlens.mobile.nodes.NodeChoice
import it.artlens.mobile.nodes.NodeDirectory
import it.artlens.mobile.nodes.manualNode
import it.artlens.mobile.nodes.parseEdgeAddress
import it.artlens.mobile.testtools.TestPlace
import java.time.Instant
import kotlin.math.ceil
import kotlin.time.Duration
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.HttpUrl
import okhttp3.OkHttpClient

/**
 * @property distanceM from the user.
 * @property bearingDeg direction from the user, from the geographic north. Null on the spot.
 * @property side null when the direction of the camera is not known.
 */
data class NearbyArtwork(val card: ArtworkDto, val distanceM: Double, val bearingDeg: Double?, val side: Side?)

data class NearbyState(
    /** False until the saved catalogue is in memory. */
    val loaded: Boolean = false,
    val downloading: Boolean = false,
    val catalog: LocalCatalog? = null,
    /** Edges for the last position, null until the first download. */
    val nodes: NodeChoice? = null,
    /** False when [nodes] comes from the saved list, because the cloud did not answer. */
    val cloudAnswered: Boolean = true,
    /** Address written by the user, null when only the nodes of the cloud are used. */
    val manualEdge: HttpUrl? = null,
    /** Not null when an invented position replaces the real one. */
    val testPlace: TestPlace? = null,
    val position: PositionStatus = PositionStatus.Searching,
    val compass: CompassStatus = CompassStatus.Waiting,
    /** The direction that would be sent with a photo, null without a position. */
    val heading: Heading? = null,
    /** Saved artworks around the user, the ones in front of the camera first. Null when the position is not usable. */
    val artworks: List<NearbyArtwork>? = null,
    /** For the map only. Null until the first download. */
    val mapCards: MapCards? = null,
    /** Why the last download failed. It stays until one works, not to appear and disappear at every automatic attempt. */
    val problem: ApiException? = null,
) {
    /** False while the catalogue is downloading: only one download at a time, and always from the chosen edge. */
    fun canChangeCatalog(analyzing: Boolean): Boolean = loaded && !downloading && !analyzing

    /** Null when the position cannot be used. */
    val area: SearchArea? get() = testPlace?.area ?: (position as? PositionStatus.Ready)?.area
}

/**
 * Position, direction and edges of the user, with the catalogue of the artworks around. It keeps the catalogue updated while
 * the app is visible.
 *
 * @param canDownload false when a download must wait.
 */
class NearbyCatalog(
    application: Application,
    private val scope: CoroutineScope,
    cloud: CloudApi,
    private val client: OkHttpClient,
    private val token: suspend (refresh: Boolean) -> String?,
    private val canDownload: () -> Boolean,
) {
    private val database = Room.databaseBuilder(application, CatalogDatabase::class.java, "catalog.db")
        // Only copies: after a change of the tables they are downloaded again.
        .fallbackToDestructiveMigration(dropAllTables = true)
        .build()
    private val directory = NodeDirectory(cloud, database.nodes(), ::now)
    private val repository = CatalogRepository(database.catalog(), ::edge)
    private val tracker = PositionTracker(GoogleLocationSource(application), now = ::now)
    private val compass = CompassTracker(AndroidCompassSource(application), ::now)
    // The name is the one of the first test screen: a new one would lose the choices already made.
    private val settings = application.getSharedPreferences("test_screen", Context.MODE_PRIVATE)
    private val mapCatalog = MapCatalog(::edge, ::now)
    private var following: Job? = null
    private var mapDownload: Job? = null

    /** Only in memory: the position of the user is never saved. */
    private var downloadedFrom: PointDto? = null
    private var nextAutomaticDownload = Duration.ZERO
    private val _state = MutableStateFlow(NearbyState(testPlace = savedTestPlace(), manualEdge = savedEdge()))
    val state: StateFlow<NearbyState> = _state.asStateFlow()

    init {
        directory.manual = _state.value.manualEdge?.let(::manualNode)
        scope.launch {
            val saved = repository.saved()
            _state.update { it.copy(loaded = true, catalog = saved) }
        }
    }

    /** While the app is visible. Call it again after a change of the permission. */
    fun startFollowing() {
        following?.cancel()
        following = scope.launch {
            launch { tracker.run() }
            launch { compass.run() }
            while (isActive) {
                updatePosition()
                updateMap()
                delay(1.seconds)
            }
        }
    }

    fun stopFollowing() {
        following?.cancel()
    }

    /** @param place null for the real position. */
    fun useTestPlace(place: TestPlace?) {
        settings.edit().putString(TEST_PLACE_KEY, place?.name).apply()
        downloadedFrom = null
        nextAutomaticDownload = Duration.ZERO
        _state.update { it.copy(testPlace = place, problem = null) }
        updatePosition()
    }

    /** @return false when the address cannot be used: then nothing changes. */
    fun useEdge(address: String): Boolean {
        val url = parseEdgeAddress(address) ?: return false
        changeEdge(url)
        return true
    }

    /** Back to the nodes of the cloud only. */
    fun removeEdge() = changeEdge(null)

    private fun changeEdge(url: HttpUrl?) {
        settings.edit().putString(EDGE_KEY, url?.toString()).apply()
        directory.manual = url?.let(::manualNode)
        // The catalogue must come from the new edge.
        downloadedFrom = null
        nextAutomaticDownload = Duration.ZERO
        mapDownload?.cancel()
        mapCatalog.forget()
        _state.update { it.copy(manualEdge = url, nodes = null, mapCards = null, problem = null) }
        updatePosition()
    }

    private fun savedEdge(): HttpUrl? = settings.getString(EDGE_KEY, null)?.let(::parseEdgeAddress)

    private fun savedTestPlace(): TestPlace? =
        settings.getString(TEST_PLACE_KEY, null)?.let { name -> TestPlace.entries.find { it.name == name } }

    /** Another user may have access where the previous one did not. */
    fun userChanged() {
        nextAutomaticDownload = Duration.ZERO
        mapCatalog.forget()
        _state.update { it.copy(problem = null) }
    }

    /** The catalogue follows the user, or the chosen test place. */
    private fun updatePosition() {
        val direction = compass.status()
        _state.update { it.copy(position = tracker.status(), compass = direction) }
        val area = _state.value.area
        val heading = headingIn(area, (direction as? CompassStatus.Ready)?.direction)
        _state.update {
            it.copy(heading = heading, artworks = area?.let { a -> it.catalog?.within(a)?.cards?.around(a.center, heading) })
        }
        if (area == null || !needsNewCatalog(downloadedFrom, area.center)) return
        if (now() >= nextAutomaticDownload) download(area)
    }

    /** After the artworks around the user, which the photos need, and only from edges that have just answered. */
    private fun updateMap() {
        val state = _state.value
        val area = state.area ?: return
        val ready = downloadedFrom != null && state.problem == null && state.canChangeCatalog(analyzing = !canDownload())
        if (!ready || mapDownload?.isActive == true || !mapCatalog.isNeeded(area.center)) return
        mapDownload = scope.launch {
            val cards = mapCatalog.download(nodesFor(area), area, ::nodeFailed) ?: return@launch
            Log.i(TAG, "map artworks=${cards.cards.size} total_in_radius=${cards.totalInRadius} simulated_position=${area.simulated}")
            _state.update { it.copy(mapCards = cards) }
        }
    }

    /** Where a photo taken now is, null when it is not known. */
    suspend fun areaForShot(): SearchArea? = _state.value.testPlace?.area ?: tracker.areaForShot()

    /** The direction is real also with an invented position, so that the compass can be tried and shown indoors. */
    fun headingIn(area: SearchArea?, direction: CameraDirection?): Heading? =
        if (area == null) null else direction?.toHeading(magneticDeclinationDeg(area.center, Instant.now()))

    /** To be read when the user takes the photo. */
    fun cameraDirection(): CameraDirection? = compass.direction()

    /** Asked by the user, only with a position. */
    fun refreshCatalog() {
        mapCatalog.forget()
        _state.value.area?.let { download(it, newNodes = true) }
    }

    /** @param newNodes true to ask the cloud for the nodes also when the last list is recent. */
    private fun download(area: SearchArea, newNodes: Boolean = false) {
        if (!_state.value.canChangeCatalog(analyzing = !canDownload())) return
        _state.update { it.copy(downloading = true) }
        scope.launch {
            try {
                val nodes = findNodes(area, newNodes)
                val catalog = repository.refresh(nodes, area.center, ceil(area.radiusM).toInt(), ::nodeFailed)
                downloadedFrom = area.center
                Log.i(
                    TAG,
                    "catalog node=${catalog.nodeId} version=${catalog.catalogVersion} artworks=${catalog.cards.size} " +
                        "total_in_radius=${catalog.totalInRadius} " +
                        "simulated_position=${area.simulated}",
                )
                _state.update { it.copy(catalog = catalog, problem = null) }
            } catch (e: ApiException) {
                Log.w(TAG, "catalog failed: ${e.message}")
                nextAutomaticDownload = now() + RETRY_AFTER
                _state.update { it.copy(problem = e) }
            } finally {
                _state.update { it.copy(downloading = false) }
            }
        }
    }

    /** When the cloud does not answer, the saved list is good enough: the edges rarely change. */
    private suspend fun findNodes(area: SearchArea, force: Boolean): List<EdgeNode> {
        val cloudAnswered = try {
            directory.update(area.center, force)
            true
        } catch (e: ApiException) {
            Log.w(TAG, "nodes failed, using the saved ones: ${e.message}")
            false
        }
        val choice = directory.around(area.center)
        Log.i(TAG, "nodes=${choice.nodes.map { it.nodeId }} covering=${choice.covering} from_cloud=$cloudAnswered")
        _state.update { it.copy(nodes = choice, cloudAnswered = cloudAnswered) }
        return choice.nodes
    }

    /** An edge that does not answer goes after the others for a while. */
    fun nodeFailed(node: EdgeNode, problem: ApiException) {
        Log.w(TAG, "node=${node.nodeId} failed: ${problem.message}")
        if (problem is ApiException.Unreachable) directory.unreachable(node)
    }

    fun edge(node: EdgeNode) = EdgeApi(node.url, client, token = token)

    /**
     * Edges for a photo, in order of preference. Empty when only the cloud is left.
     *
     * @param area null for a photo without a position.
     */
    suspend fun nodesFor(area: SearchArea?): List<EdgeNode> =
        if (area != null) {
            directory.around(area.center).nodes.ifEmpty { findNodes(area, force = false) }
        } else {
            directory.withoutPosition(lastUsed = _state.value.catalog?.nodeId)
        }

    fun close() = database.close()

    private fun now(): Duration = SystemClock.elapsedRealtimeNanos().nanoseconds

    private companion object {
        const val TAG = "RecognitionTest"
        const val TEST_PLACE_KEY = "test_place"
        const val EDGE_KEY = "manual_edge"

        /** After a failed automatic download. The button works at any time. */
        val RETRY_AFTER = 60.seconds
    }
}
