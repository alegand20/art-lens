package it.artlens.mobile.measure

import kotlinx.serialization.Serializable
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.HttpUrl

/**
 * Bytes of the contents sent and received, without the headers, as the edge counts them. They are the ones on the network:
 * a compressed answer counts as compressed.
 */
@Serializable
data class TrafficTotals(
    val edgeUp: Long = 0,
    val edgeDown: Long = 0,
    val cloudUp: Long = 0,
    val cloudDown: Long = 0,
    /** How many times the cloud was asked for the outcome. */
    val polls: Int = 0,
)

/** Counts the calls of the measures only: they have their own client. @param cloud every other server is an edge. */
class Traffic(private val cloud: HttpUrl) : EventListener() {
    private var counted = TrafficTotals()

    @Synchronized
    fun reset() {
        counted = TrafficTotals()
    }

    @Synchronized
    fun totals(): TrafficTotals = counted

    @Synchronized
    override fun callStart(call: Call) {
        if (call.isToCloud() && "recognitions" in call.request().url.pathSegments) counted = counted.copy(polls = counted.polls + 1)
    }

    @Synchronized
    override fun requestBodyEnd(call: Call, byteCount: Long) {
        counted = if (call.isToCloud()) counted.copy(cloudUp = counted.cloudUp + byteCount) else counted.copy(edgeUp = counted.edgeUp + byteCount)
    }

    @Synchronized
    override fun responseBodyEnd(call: Call, byteCount: Long) {
        counted = if (call.isToCloud()) counted.copy(cloudDown = counted.cloudDown + byteCount) else counted.copy(edgeDown = counted.edgeDown + byteCount)
    }

    private fun Call.isToCloud() = request().url.let { it.host == cloud.host && it.port == cloud.port }
}
