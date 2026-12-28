package it.artlens.mobile.history

import it.artlens.mobile.catalog.ArtworkCardDto
import it.artlens.mobile.network.contractJson
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject

/** Body of `PUT /v1/history/{request_id}`. It never contains the photo or the position of the user. */
@Serializable
data class HistoryEntryDto(
    @SerialName("recognized_at") val recognizedAt: String,
    val mode: String,
    val status: String,
    @SerialName("resolved_by") val resolvedBy: String,
    val artwork: ArtworkCardDto,
)

/** Answer of `GET /v1/history`, from the most recent entry. */
@Serializable
data class HistoryPageDto(val items: List<HistoryItemDto>, @SerialName("next_cursor") val nextCursor: String?)

@Serializable
data class HistoryItemDto(
    @SerialName("request_id") val requestId: String,
    @SerialName("recognized_at") val recognizedAt: String,
    val mode: String,
    val status: String,
    @SerialName("resolved_by") val resolvedBy: String,
    val artwork: ArtworkCardDto,
) {
    fun toEntry() = HistoryEntryDto(recognizedAt, mode, status, resolvedBy, artwork)
}

/** The contract wants `references` in every card, always empty in the history. */
fun HistoryEntryDto.toRequestJson(): String {
    val entry = contractJson.encodeToJsonElement(this).jsonObject
    val artwork = JsonObject(entry.getValue("artwork").jsonObject + ("references" to JsonArray(emptyList())))
    return JsonObject(entry + ("artwork" to artwork)).toString()
}
