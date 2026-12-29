package it.artlens.mobile.search

import it.artlens.mobile.location.Heading
import it.artlens.mobile.location.SearchArea
import it.artlens.mobile.recognition.CaptureMode
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

data class ArtworkName(val artworkId: String, val name: String)

/**
 * One question to the edges and to the cloud about one photo. A retry sends the same object again, so the cloud can recognize the same
 * [requestId]. When the question changes, the id changes too, otherwise the old answer would come back.
 *
 * @property area null when the position is not usable or does not matter: then the request is `image_only`.
 * @property heading where the camera pointed at the shot, null when it is not known or not reliable. Only a hint.
 * @property candidateIds best local candidates, only a hint for the edge.
 * @property excluded artworks refused by the user.
 */
data class SearchRequest(
    val capturedAt: Instant,
    val area: SearchArea?,
    val candidateIds: List<String> = emptyList(),
    val excluded: List<ArtworkName> = emptyList(),
    val heading: Heading? = null,
    val requestId: String = UUID.randomUUID().toString(),
) {
    val mode: CaptureMode get() = if (area == null) CaptureMode.IMAGE_ONLY else CaptureMode.ON_SITE

    /** "It is not this artwork". */
    fun without(artwork: ArtworkName) = copy(
        candidateIds = candidateIds - artwork.artworkId,
        excluded = (excluded + artwork).distinctBy { it.artworkId },
        requestId = UUID.randomUUID().toString(),
    )

    /** "It was the photo of a picture": position, direction and the candidates chosen with them are not sent. */
    fun asPicture() = copy(area = null, heading = null, candidateIds = emptyList(), requestId = UUID.randomUUID().toString())

    fun toMetadata() = RecognitionMetadataDto(
        requestId = requestId,
        capturedAt = capturedAt.truncatedTo(ChronoUnit.SECONDS).toString(),
        mode = mode.contractName,
        location = area?.let { MeasuredPointDto(it.center.lat, it.center.lon, it.errorM) },
        headingDeg = heading?.degrees,
        headingAccuracyDeg = heading?.accuracyDeg,
        candidateIds = candidateIds.take(MAX_CANDIDATES),
        excludedIds = excluded.map { it.artworkId },
        ocrText = null,
        // The descriptions are in English, whatever the language of the app.
        language = "en",
    )

    private companion object {
        const val MAX_CANDIDATES = 5
    }
}
