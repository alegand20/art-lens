package it.artlens.mobile.nodes

import it.artlens.mobile.catalog.PointDto
import it.artlens.mobile.network.ApiClient
import it.artlens.mobile.network.decode
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Duration

/** Answer of `GET /v1/nodes`. Only the fields that the app uses. */
@Serializable
data class NodeListDto(val nodes: List<NodeDto>)

@Serializable
data class NodeDto(
    @SerialName("node_id") val nodeId: String,
    val center: PointDto,
    @SerialName("radius_m") val radiusM: Double,
    @SerialName("base_url") val baseUrl: String,
    val enabled: Boolean,
)

/** Client of the cloud. For now it only gives the addresses of the edges. @param token see [ApiClient]. */
class CloudApi(baseUrl: HttpUrl, client: OkHttpClient = OkHttpClient(), token: suspend (refresh: Boolean) -> String? = { null }) {
    private val api = ApiClient(baseUrl, client, token)

    /** In order of preference for this position. The cloud receives it with an error of about 100 m, enough to choose. */
    suspend fun nodes(position: PointDto): List<NodeDto> {
        val url = api.url("v1/nodes")
            .addQueryParameter("lat", position.lat.rounded())
            .addQueryParameter("lon", position.lon.rounded())
            .build()
        return api.execute(Request.Builder().url(url), NODES_TIMEOUT) { it.decode<NodeListDto>() }.nodes
    }

    private fun Double.rounded(): String = BigDecimal(this).setScale(3, RoundingMode.HALF_UP).toPlainString()

    private companion object {
        /** PROVISIONAL: the cloud may need some seconds to start, but there is a saved list to go on with. */
        val NODES_TIMEOUT: Duration = Duration.ofSeconds(10)
    }
}
