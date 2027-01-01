package it.artlens.mobile.search

import it.artlens.mobile.catalog.EdgeApi
import it.artlens.mobile.network.ApiException
import it.artlens.mobile.nodes.CloudApi
import it.artlens.mobile.nodes.EdgeNode
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Where the photo is now, to tell the user. */
enum class SearchStep { EDGE, CLOUD, WAITING_FOR_CLOUD }

/**
 * Nobody gave an outcome. It does not mean that the artwork is unknown.
 *
 * @property step where the search stopped, [problem] is the last one met there.
 * @property edgeSearched true when an edge compared the photo with all its artworks without finding it.
 * @property cloudHasPhoto true when the cloud may still be searching: it must be asked for the outcome, not for a new search.
 */
class SearchFailure(
    val problem: ApiException,
    val step: SearchStep,
    val edgeSearched: Boolean,
    val cloudHasPhoto: Boolean,
) : Exception("${step.name.lowercase()}: ${problem.message}", problem) {
    /** Then the phone may show what it found: edge and cloud are more reliable, but they did not search. */
    val nobodySearched: Boolean get() = !edgeSearched && !cloudHasPhoto
}

/**
 * Sends a photo to the edges of the area, one after the other, and then to the cloud. Every attempt has the same photo and
 * the same `request_id`: this is how the cloud avoids paying Gemini twice for the same question.
 *
 * @param onEdgeFailure called for every edge that does not give an outcome.
 * @param cloudAfterEdge false for the measures: an edge that does not work must stop them, because a photo that goes to the
 * cloud instead would mix two configurations and pay Gemini for nothing.
 */
class PhotoSearch(
    private val cloud: CloudApi,
    private val edge: (EdgeNode) -> EdgeApi,
    private val onEdgeFailure: (EdgeNode, ApiException) -> Unit = { _, _ -> },
    private val busyWaits: List<Duration> = BUSY_WAITS,
    private val outcomeWaits: List<Duration> = OUTCOME_WAITS,
    private val cloudAfterEdge: Boolean = true,
) {
    /** One photo at a time, not to saturate the servers. */
    private val turn = Mutex()

    /** What is known about the search until now. */
    private class Progress(var step: SearchStep, var edgeSearched: Boolean, val onStep: (SearchStep) -> Unit) {
        fun moveTo(next: SearchStep) {
            step = next
            onStep(next)
        }
    }

    /**
     * @param nodes in order of preference, may be empty.
     * @param photo prepared only when its turn comes, see [uploadJpeg].
     * @throws SearchFailure when nobody gives an outcome.
     */
    suspend fun search(
        nodes: List<EdgeNode>,
        request: SearchRequest,
        onStep: (SearchStep) -> Unit = {},
        photo: suspend () -> ByteArray,
    ): SearchAnswer {
        val progress = Progress(SearchStep.EDGE, edgeSearched = false, onStep)
        try {
            return turn.withLock {
                val jpeg = photo()
                askEdges(nodes, jpeg, request, progress) ?: run {
                    progress.moveTo(SearchStep.CLOUD)
                    askCloud(jpeg, request)
                }
            }
        } catch (_: ApiException.StillSearching) {
            // The next photo can start: here there is only to wait.
            return waitForOutcome(request, progress, outcomeWaits)
        } catch (e: ApiException) {
            throw SearchFailure(e, progress.step, progress.edgeSearched, cloudHasPhoto = false)
        }
    }

    /** After a [failure] with the photo in the cloud: it only asks again for the outcome. */
    suspend fun resume(failure: SearchFailure, request: SearchRequest, onStep: (SearchStep) -> Unit = {}): SearchAnswer =
        waitForOutcome(request, Progress(failure.step, failure.edgeSearched, onStep), listOf(Duration.ZERO) + outcomeWaits)

    /** Null when the cloud must be asked directly. */
    private suspend fun askEdges(
        nodes: List<EdgeNode>,
        jpeg: ByteArray,
        request: SearchRequest,
        progress: Progress,
    ): SearchAnswer? {
        for (node in nodes) {
            try {
                return markMock(edge(node).recognize(jpeg, request))
            } catch (e: ApiException) {
                onEdgeFailure(node, e)
                if (!cloudAfterEdge && e !is ApiException.StillSearching) throw e
                when (e) {
                    // The problem is the user or the photo: it would be the same everywhere.
                    is ApiException.NoToken, is ApiException.Unauthorized, is ApiException.Refused -> throw e
                    is ApiException.StillSearching -> {
                        progress.edgeSearched = true
                        throw e
                    }
                    // The other edges of the area have the same artworks.
                    is ApiException.CloudUnreachable -> {
                        progress.edgeSearched = true
                        return null
                    }
                    // The user has already waited for long.
                    is ApiException.TooSlow -> return null
                    is ApiException.Unreachable, is ApiException.Unavailable, is ApiException.NotFound,
                    is ApiException.NoNode, is ApiException.InvalidAnswer,
                    -> Unit
                }
            }
        }
        return null
    }

    /** A real edge passes on the answer of the cloud as it is. Edge and app use the same cloud, so both know if it is a mock. */
    private fun markMock(answer: SearchAnswer): SearchAnswer =
        if (answer.resolvedBy == "cloud" && cloud.isMock) answer.copy(mock = true) else answer

    private suspend fun askCloud(jpeg: ByteArray, request: SearchRequest): SearchAnswer = try {
        busyWaits.forEach { wait ->
            try {
                return cloud.recognize(jpeg, request)
            } catch (e: ApiException.Unavailable) {
                if (!e.busy) throw e
            }
            delay(wait)
        }
        cloud.recognize(jpeg, request)
    } catch (_: ApiException.TooSlow) {
        // It has the photo, or it will say that it never received it.
        throw ApiException.StillSearching()
    }

    /** The contract says to ask with longer and longer pauses, and not to send the photo again. */
    private suspend fun waitForOutcome(request: SearchRequest, progress: Progress, waits: List<Duration>): SearchAnswer {
        progress.moveTo(SearchStep.WAITING_FOR_CLOUD)
        var last: ApiException = ApiException.StillSearching()
        var unreachable = 0
        for (wait in waits) {
            delay(wait)
            try {
                return cloud.outcome(request)
            } catch (e: ApiException) {
                last = e
                unreachable = if (e is ApiException.Unreachable) unreachable + 1 else 0
                if (!isWorking(e) && unreachable !in 1 until MAX_UNREACHABLE) break
            }
        }
        // The user can still sign in again and ask for the outcome.
        val userProblem = last is ApiException.NoToken || last is ApiException.Unauthorized
        throw SearchFailure(last, progress.step, progress.edgeSearched, cloudHasPhoto = isWorking(last) || userProblem)
    }

    /** Otherwise the cloud is off or not working on this photo any more, and "Riprova" can send it again. */
    private fun isWorking(problem: ApiException): Boolean = problem is ApiException.StillSearching ||
        problem is ApiException.TooSlow || (problem is ApiException.Unavailable && problem.busy)

    /** PROVISIONAL values. */
    private companion object {
        /** Times in a row: a short loss of the network is not a problem. */
        const val MAX_UNREACHABLE = 3
        val BUSY_WAITS = listOf(3, 6).map { it.seconds }

        /** Almost two minutes in all. */
        val OUTCOME_WAITS = listOf(2, 3, 5, 8, 12, 15, 15, 15, 15, 15, 15).map { it.seconds }
    }
}
