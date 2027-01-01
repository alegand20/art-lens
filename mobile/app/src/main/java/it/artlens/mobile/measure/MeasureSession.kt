package it.artlens.mobile.measure

import it.artlens.mobile.network.contractJson
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * What is compared. The names are the ones of `cloud/lens/metrics.py`, except the first: it is a trial that never leaves
 * the phone, apart from the catalogue.
 */
enum class Configuration(val label: String, val usesPhone: Boolean, val usesEdge: Boolean, val usesCloud: Boolean) {
    PHONE_ONLY("phone-only", usesPhone = true, usesEdge = false, usesCloud = false),
    DINOV2_MEGALOC("dinov2-megaloc-cloud", usesPhone = true, usesEdge = true, usesCloud = true),

    /** The edge must be started with SIFT: the app cannot know it. */
    SIFT("gps-compass-sift-cloud", usesPhone = false, usesEdge = true, usesCloud = true),
    CLOUD_ONLY("cloud-only", usesPhone = false, usesEdge = false, usesCloud = true),
    ;

    /** The phone takes the catalogue from it. */
    val needsNode: Boolean get() = usesPhone || usesEdge
}

/**
 * What does not change during a session.
 *
 * @property nodeUrl only to go on with the same edge. It may be private: it is never exported nor logged.
 * @property userId the cloud gives an outcome only to the user who asked.
 * @property mock true when any server of the session is a mock: then nothing of it is a result.
 */
@Serializable
data class SessionStart(
    val id: String,
    val configuration: Configuration,
    val datasetVersion: String,
    val datasetId: String,
    val startedAt: String,
    val appVersion: String,
    val device: String,
    val userId: String,
    val nodeId: String?,
    val nodeUrl: String?,
    val catalogVersion: Long?,
    val mock: Boolean,
)

/** One photo of one session. Times and bytes are null when nobody measured them. */
@Serializable
data class MeasureRow(
    val sampleId: String,
    val requestId: String,
    val startedAt: String,
    val mode: String,
    val status: String,
    val artworkId: String? = null,
    val artworkName: String? = null,
    val resolvedBy: String? = null,
    val error: String? = null,
    val attempts: Int = 1,
    /** True when the outcome was asked after an interruption: its times are not known. */
    val recovered: Boolean = false,
    val phoneOutcome: String? = null,
    val phoneBestId: String? = null,
    val phoneBestSimilarity: Float? = null,
    val phoneSecondSimilarity: Float? = null,
    /** The app would have asked the user before sending the photo. Here it is sent anyway. */
    val qualityProblem: String? = null,
    val totalMs: Double? = null,
    val openMs: Double? = null,
    val embedMs: Double? = null,
    val compareMs: Double? = null,
    val searchMs: Double? = null,
    val edgeMs: Double? = null,
    val cloudMs: Double? = null,
    val traffic: TrafficTotals? = null,
    val catalogVersion: Long? = null,
    val catalogMs: Double? = null,
    val catalogBytes: Long? = null,
    val network: String? = null,
)

/** What happens in a session, in order. */
@Serializable
sealed interface MeasureEvent {
    /** Written before the photo leaves the phone: after an interruption the same [requestId] avoids paying Gemini twice. */
    @Serializable
    @SerialName("started")
    data class Started(val sampleId: String, val requestId: String, val capturedAt: String) : MeasureEvent

    @Serializable
    @SerialName("finished")
    data class Finished(val row: MeasureRow) : MeasureEvent

    /** All the photos are done. @property catalogVersion read again at the end, null without an edge. */
    @Serializable
    @SerialName("closed")
    data class Closed(val at: String, val catalogVersion: Long?) : MeasureEvent

    /** The photos with a technical problem are done again, the others stay as they are. */
    @Serializable
    @SerialName("reopened")
    data class Reopened(val at: String) : MeasureEvent
}

/**
 * @property pending the photo that started and did not finish.
 * @property replaced the lines with a technical problem whose photo was done again. They are declared in the CSV.
 */
data class MeasureSession(
    val start: SessionStart,
    val rows: List<MeasureRow> = emptyList(),
    val pending: MeasureEvent.Started? = null,
    val attempts: Int = 0,
    val closed: MeasureEvent.Closed? = null,
    val replaced: List<MeasureRow> = emptyList(),
) {
    /** Nobody gave an outcome. A wrong, uncertain or unknown one is a result: doing it again would be cheating. */
    val failed: List<MeasureRow> get() = rows.filter { it.status == MeasureRunner.ERROR || it.status == MeasureRunner.TIMEOUT }

    /** The artworks were not the same for all the photos: the session must be done again. */
    val catalogChanged: Boolean get() = closed != null && closed.catalogVersion != start.catalogVersion

    fun isDone(sampleId: String) = rows.any { it.sampleId == sampleId }

    operator fun plus(event: MeasureEvent): MeasureSession = when (event) {
        is MeasureEvent.Started -> copy(pending = event, attempts = if (pending?.sampleId == event.sampleId) attempts + 1 else 1)
        is MeasureEvent.Finished -> copy(rows = rows + event.row, pending = null, attempts = 0)
        is MeasureEvent.Closed -> copy(closed = event)
        is MeasureEvent.Reopened -> copy(rows = rows - failed.toSet(), replaced = replaced + failed, closed = null)
    }
}

/**
 * The sessions as files, one line for every event. Android may close the app at any moment: what is written is never
 * written again, and only the last line can be incomplete.
 */
class SessionStore(private val folder: File) {

    /** From the oldest. */
    fun read(): List<MeasureSession> = folder.listFiles { file -> file.name.endsWith(END) }.orEmpty().sortedBy { it.name }.mapNotNull { file ->
        removeIncompleteLine(file)
        val lines = file.readLines()
        if (lines.isEmpty()) return@mapNotNull null
        val start = contractJson.decodeFromString<SessionStart>(lines.first())
        lines.drop(1).fold(MeasureSession(start)) { session, line -> session + contractJson.decodeFromString<MeasureEvent>(line) }
    }

    fun create(start: SessionStart): MeasureSession {
        folder.mkdirs()
        append(start.id, contractJson.encodeToString(start))
        return MeasureSession(start)
    }

    fun add(session: MeasureSession, event: MeasureEvent): MeasureSession {
        append(session.start.id, contractJson.encodeToString(MeasureEvent.serializer(), event))
        return session + event
    }

    private fun append(id: String, line: String) = FileOutputStream(File(folder, id + END), true).use {
        it.write("$line\n".encodeToByteArray())
        it.fd.sync()
    }

    private fun removeIncompleteLine(file: File) {
        val complete = file.readBytes().lastIndexOf('\n'.code.toByte()) + 1L
        if (complete < file.length()) RandomAccessFile(file, "rw").use { it.setLength(complete) }
    }

    private companion object {
        const val END = ".jsonl"
    }
}
