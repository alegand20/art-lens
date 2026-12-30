package it.artlens.mobile.search

import it.artlens.mobile.catalog.ArtworkCardDto
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** The `metadata` part of `POST /v1/recognize`. No default values: a missing one is sent as null. */
@Serializable
data class RecognitionMetadataDto(
    @SerialName("request_id") val requestId: String,
    @SerialName("captured_at") val capturedAt: String,
    val mode: String,
    val location: MeasuredPointDto?,
    @SerialName("heading_deg") val headingDeg: Double?,
    @SerialName("heading_accuracy_deg") val headingAccuracyDeg: Double?,
    @SerialName("candidate_ids") val candidateIds: List<String>,
    @SerialName("excluded_ids") val excludedIds: List<String>,
    @SerialName("ocr_text") val ocrText: String?,
    val language: String,
)

@Serializable
data class MeasuredPointDto(val lat: Double, val lon: Double, @SerialName("accuracy_m") val accuracyM: Double?)

/** Answer of `POST /v1/recognize`. Only the fields that the app uses. */
@Serializable
data class RecognitionResultDto(
    @SerialName("request_id") val requestId: String,
    val status: String,
    @SerialName("resolved_by") val resolvedBy: String?,
    val artwork: ArtworkCardDto?,
)

@Serializable
data class ErrorDto(val error: ErrorBodyDto)

@Serializable
data class ErrorBodyDto(val code: String)
