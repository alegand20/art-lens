package it.artlens.mobile.measure

import it.artlens.mobile.catalog.LocalCatalog
import it.artlens.mobile.location.SearchArea
import it.artlens.mobile.network.ApiException
import it.artlens.mobile.photo.PhotoResult
import it.artlens.mobile.recognition.CaptureMode
import it.artlens.mobile.recognition.LocalDecision
import it.artlens.mobile.search.SearchAnswer
import it.artlens.mobile.search.SearchFailure
import it.artlens.mobile.search.SearchRequest
import it.artlens.mobile.search.SearchStep
import java.io.IOException
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import kotlin.time.Duration
import kotlin.time.DurationUnit

/** What the app does with one photo. The tests replace it, because the computer cannot open the photos as the phone does. */
interface PhotoPath {
    /** The artworks around the photo, from the edge of the session. @throws ApiException */
    suspend fun catalog(area: SearchArea): LocalCatalog

    /** @return the version of the catalogue now, null without an edge. @throws ApiException */
    suspend fun catalogVersion(): Long?

    suspend fun compare(sample: Sample, catalog: LocalCatalog?, capturedAt: Instant): PhotoResult

    /**
     * @param resumed see [it.artlens.mobile.photo.PhotoPipeline.ask].
     * @throws SearchFailure when nobody gives an outcome.
     * @throws IOException when the photo cannot be prepared.
     */
    suspend fun search(sample: Sample, request: SearchRequest, resumed: SearchFailure?): SearchAnswer
}

/** The session cannot go on, and its last photo is not finished. It does not mean that an artwork is unknown. */
class MeasureStopped(val problem: ApiException) : Exception(problem.message, problem)

/** Runs one session, one photo at a time, so that the measured times are not affected by the others. */
class MeasureRunner(
    private val path: PhotoPath,
    private val traffic: Traffic,
    private val network: () -> String,
    private val now: () -> Duration,
    /** Also during a cancellation: what was paid must not be lost. */
    private val save: suspend (MeasureSession, MeasureEvent) -> MeasureSession,
) {
    /**
     * From the first photo that is not finished.
     *
     * @param pause asked before every photo, true to stop there.
     * @throws MeasureStopped when a server does not work: the next photos would have the same problem.
     */
    suspend fun run(session: MeasureSession, samples: List<Sample>, pause: () -> Boolean) {
        var current = session
        try {
            for (sample in samples) {
                if (current.isDone(sample.id)) continue
                if (pause()) return
                val before = current.pending?.takeIf { it.sampleId == sample.id }
                val started = before ?: MeasureEvent.Started(sample.id, UUID.randomUUID().toString(), Instant.now().truncatedTo(ChronoUnit.SECONDS).toString())
                current = save(current, started)
                val recovered = if (before != null && current.start.configuration.usesCloud) recover(sample, started) else null
                val row = recovered ?: measure(sample, started, current.start.configuration)
                current = save(current, MeasureEvent.Finished(row.copy(attempts = current.attempts)))
            }
            if (current.closed == null) save(current, MeasureEvent.Closed(Instant.now().toString(), path.catalogVersion()))
        } catch (e: SearchFailure) {
            throw MeasureStopped(e.problem)
        } catch (e: ApiException) {
            throw MeasureStopped(e)
        }
    }

    /** The cloud may have finished in the meantime. Null when it has not, and the same photo can be sent again. */
    private suspend fun recover(sample: Sample, started: MeasureEvent.Started): MeasureRow? {
        val answer = try {
            path.search(sample, request(sample, started), ASK_THE_OUTCOME)
        } catch (e: SearchFailure) {
            // Never received, or the search failed and the cloud accepts the same request again.
            val canSendAgain = e.problem is ApiException.NotFound || (e.problem is ApiException.Unavailable && !e.problem.busy)
            return if (canSendAgain) null else throw e
        }
        return row(sample, started).with(answer).copy(recovered = true)
    }

    private suspend fun measure(sample: Sample, started: MeasureEvent.Started, configuration: Configuration): MeasureRow {
        var row = row(sample, started)
        var catalog: LocalCatalog? = null
        if (configuration.usesPhone && sample.area != null) {
            // The app downloads it while the user walks, before the photo: it is not part of the time of the photo.
            traffic.reset()
            val start = now()
            val downloaded = path.catalog(sample.area)
            catalog = downloaded
            row = row.copy(catalogMs = since(start), catalogBytes = traffic.totals().edgeDown, catalogVersion = downloaded.catalogVersion)
        }
        traffic.reset()
        val start = now()
        var request = request(sample, started)
        if (configuration.usesPhone) {
            val result = path.compare(sample, catalog, Instant.parse(started.capturedAt))
            if (result.unreadable) return row.copy(status = ERROR, error = "unreadable photo")
            row = row.with(result)
            result.report?.recognized?.let {
                return row.copy(status = "recognized", artworkId = it.artworkId, artworkName = it.name, resolvedBy = "mobile", totalMs = since(start)).withTraffic()
            }
            if (!configuration.usesEdge) return row.copy(status = NOT_SENT, totalMs = since(start)).withTraffic()
            request = result.request!!.copy(requestId = started.requestId)
        }
        val searchStart = now()
        val answer = try {
            path.search(sample, request, resumed = null)
        } catch (e: SearchFailure) {
            // Only this photo has a problem, and it would be refused again.
            if (e.problem !is ApiException.Refused) throw e
            return row.copy(status = ERROR, error = e.problem.message, totalMs = since(start), searchMs = since(searchStart)).withTraffic()
        } catch (e: IOException) {
            if (e is ApiException) throw e
            return row.copy(status = ERROR, error = "the photo cannot be prepared")
        }
        return row.with(answer).copy(totalMs = since(start), searchMs = since(searchStart)).withTraffic()
    }

    /** Without the phone there are no candidates: the edge and the cloud have the position and the direction. */
    private fun request(sample: Sample, started: MeasureEvent.Started) =
        SearchRequest(Instant.parse(started.capturedAt), sample.area, heading = sample.heading, requestId = started.requestId)

    private fun row(sample: Sample, started: MeasureEvent.Started): MeasureRow {
        val mode = if (sample.area == null) CaptureMode.IMAGE_ONLY else CaptureMode.ON_SITE
        return MeasureRow(sample.id, started.requestId, started.capturedAt, mode.contractName, status = ERROR, network = network())
    }

    private fun MeasureRow.with(result: PhotoResult): MeasureRow {
        val report = result.report
        return copy(
            phoneOutcome = when (val decision = report?.decision) {
                null -> result.direct?.name?.lowercase()
                is LocalDecision.Recognized -> "recognized"
                is LocalDecision.AskEdge -> decision.reason.name.lowercase()
            },
            phoneBestId = report?.ranking?.firstOrNull()?.artworkId,
            phoneBestSimilarity = report?.ranking?.firstOrNull()?.similarity,
            phoneSecondSimilarity = report?.ranking?.getOrNull(1)?.similarity,
            qualityProblem = result.quality?.problem?.name?.lowercase(),
            openMs = report?.openTime?.toMs(),
            embedMs = report?.embedTime?.toMs(),
            compareMs = report?.compareTime?.toMs(),
        )
    }

    private fun MeasureRow.with(answer: SearchAnswer) = copy(
        status = when (answer.outcome) {
            is SearchAnswer.Recognized -> "recognized"
            is SearchAnswer.Uncertain -> "uncertain"
            SearchAnswer.Unknown -> "unknown"
        },
        artworkId = answer.outcome.artwork?.artworkId,
        artworkName = answer.outcome.artwork?.name,
        resolvedBy = answer.resolvedBy,
        edgeMs = answer.metrics?.edgeMs,
        cloudMs = answer.metrics?.cloudMs,
    )

    private fun MeasureRow.withTraffic() = copy(traffic = this@MeasureRunner.traffic.totals())

    private fun since(start: Duration): Double = (now() - start).toMs()

    private fun Duration.toMs(): Double = toDouble(DurationUnit.MILLISECONDS)

    companion object {
        /** Technical problems are never `unknown`. */
        const val ERROR = "error"
        const val TIMEOUT = "timeout"

        /** The phone did not recognize it, and in this configuration nobody else is asked. */
        const val NOT_SENT = "not_sent"

        private val ASK_THE_OUTCOME =
            SearchFailure(ApiException.StillSearching(), SearchStep.WAITING_FOR_CLOUD, edgeSearched = false, cloudHasPhoto = true)
    }
}

/** The user gives up this photo, for example because it always has the same problem. @param problem the last one, if known. */
fun MeasureSession.skipped(sample: Sample, problem: ApiException?): MeasureRow? {
    val started = pending?.takeIf { it.sampleId == sample.id } ?: return null
    val late = problem is ApiException.TooSlow || problem is ApiException.StillSearching
    return MeasureRow(
        sample.id, started.requestId, started.capturedAt,
        (if (sample.area == null) CaptureMode.IMAGE_ONLY else CaptureMode.ON_SITE).contractName,
        status = if (late) MeasureRunner.TIMEOUT else MeasureRunner.ERROR,
        error = listOfNotNull("skipped by hand", problem?.message).joinToString(": "),
        attempts = attempts,
    )
}
