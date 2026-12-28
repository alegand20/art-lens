package it.artlens.mobile.catalog

import it.artlens.mobile.recognition.ArtworkVectors
import it.artlens.mobile.recognition.ImageEmbedder
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * Catalogue saved on the phone, usable without network.
 *
 * @property cards from the closest artwork when it was downloaded.
 * @property totalInRadius artworks that the edge has in the downloaded area, also the ones it did not send.
 * @property vectors empty when the edge uses another model: then every photo goes to the edge.
 */
class LocalCatalog(
    val nodeId: String,
    val catalogVersion: Long,
    val embeddingVersion: String,
    val downloadedAt: String,
    val cards: List<ArtworkDto>,
    val vectors: List<ArtworkVectors>,
    val totalInRadius: Int,
    /** False when the edge has other artworks here: the right one may be missing, so the phone must not decide alone. */
    val isComplete: Boolean = totalInRadius <= cards.size,
) {
    val isComparable: Boolean get() = embeddingVersion == ImageEmbedder.VERSION
}

/** The edge is the source, the database is a copy of the last downloaded area. */
class CatalogRepository(private val api: EdgeApi, private val dao: CatalogDao) {

    /** Null until the first download. */
    suspend fun saved(): LocalCatalog? = dao.read()?.toLocalCatalog()

    /** Replaces the saved catalogue. @throws EdgeException when it fails: the saved catalogue does not change. */
    suspend fun refresh(position: PointDto, radiusM: Int): LocalCatalog {
        val rows = api.nearbyArtworks(position, radiusM).toRows(downloadedAt = Instant.now())
        dao.replace(rows)
        return rows.toLocalCatalog()
    }
}

/** Checks the vectors before anything is saved. Vectors of another model are not saved: they cannot be compared. */
fun NearbyCatalogDto.toRows(downloadedAt: Instant): CatalogRows {
    val comparable = embeddingVersion == ImageEmbedder.VERSION
    if (artworks.distinctBy { it.artworkId }.size != artworks.size) {
        throw EdgeException.InvalidAnswer("The catalogue contains the same artwork twice")
    }
    return CatalogRows(
        CatalogEntity(nodeId, catalogVersion, embeddingVersion, downloadedAt.truncatedTo(ChronoUnit.SECONDS).toString(), totalInRadius),
        artworks.mapIndexed { index, artwork ->
            val card = contractJson.encodeToString(artwork.copy(references = emptyList()))
            val references = if (comparable) artwork.references.distinctBy { it.imageId } else emptyList()
            ArtworkWithReferences(
                ArtworkEntity(artwork.artworkId, index, card),
                references.map { ReferenceEntity(artwork.artworkId, it.imageId, it.vectorBytes()) },
            )
        },
    )
}

private fun ReferenceDto.vectorBytes(): ByteArray = try {
    EmbeddingCodec.bytesFromBase64(embeddingB64)
} catch (e: IllegalArgumentException) {
    throw EdgeException.InvalidAnswer("Wrong vector for image $imageId", e)
}

fun CatalogRows.toLocalCatalog() = LocalCatalog(
    nodeId = catalog.nodeId,
    catalogVersion = catalog.catalogVersion,
    embeddingVersion = catalog.embeddingVersion,
    downloadedAt = catalog.downloadedAt,
    cards = artworks.map { contractJson.decodeFromString<ArtworkDto>(it.artwork.card) },
    vectors = artworks.map { row ->
        ArtworkVectors(row.artwork.artworkId, row.references.map { EmbeddingCodec.fromBytes(it.vector) })
    },
    totalInRadius = catalog.totalInRadius,
)
