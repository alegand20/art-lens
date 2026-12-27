package it.artlens.mobile.catalog

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Clients must ignore unknown fields (API contract). */
val contractJson = Json { ignoreUnknownKeys = true }

/** Answer of `GET /v1/artworks`, API contract 1.3. Only the fields that the app uses. */
@Serializable
data class NearbyCatalogDto(
    @SerialName("node_id") val nodeId: String,
    @SerialName("catalog_version") val catalogVersion: Long,
    @SerialName("embedding_version") val embeddingVersion: String,
    @SerialName("total_in_radius") val totalInRadius: Int,
    /** From the closest one. */
    val artworks: List<ArtworkDto>,
)

@Serializable
data class ArtworkDto(
    @SerialName("artwork_id") val artworkId: String,
    val name: String,
    val description: String?,
    /** A string and not an enum, so that a new type does not make the whole catalogue unreadable. */
    val type: String,
    val location: PointDto?,
    val sources: List<SourceDto>,
    val image: WebImageDto?,
    val revision: Int,
    val references: List<ReferenceDto>,
)

@Serializable
data class PointDto(val lat: Double, val lon: Double)

@Serializable
data class SourceDto(val url: String, val title: String)

@Serializable
data class WebImageDto(
    val url: String,
    @SerialName("source_url") val sourceUrl: String,
    val author: String?,
    val license: String,
)

@Serializable
data class ReferenceDto(
    @SerialName("image_id") val imageId: String,
    @SerialName("embedding_b64") val embeddingB64: String,
)
