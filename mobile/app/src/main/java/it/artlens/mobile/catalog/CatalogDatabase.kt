package it.artlens.mobile.catalog

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Relation
import androidx.room.RoomDatabase
import androidx.room.Transaction
import it.artlens.mobile.nodes.NodeDao
import it.artlens.mobile.nodes.NodeEntity

/** The only row says where the saved catalogue comes from. */
@Entity(tableName = "catalog")
data class CatalogEntity(
    val nodeId: String,
    val catalogVersion: Long,
    val embeddingVersion: String,
    /** UTC, ISO 8601. */
    val downloadedAt: String,
    /** Also the artworks that the edge did not send, because it sends only the closest ones. */
    val totalInRadius: Int,
    @PrimaryKey val id: Int = 0,
)

/** @property card JSON of the whole card without references: the app only shows it, it never searches inside. */
@Entity(tableName = "artwork")
data class ArtworkEntity(
    @PrimaryKey val artworkId: String,
    /** 0 is the closest artwork. */
    val sortOrder: Int,
    val card: String,
)

@Entity(
    tableName = "reference",
    primaryKeys = ["artworkId", "imageId"],
    foreignKeys = [
        ForeignKey(ArtworkEntity::class, ["artworkId"], ["artworkId"], onDelete = ForeignKey.CASCADE),
    ],
)
class ReferenceEntity(
    val artworkId: String,
    val imageId: String,
    /** See [EmbeddingCodec]. */
    val vector: ByteArray,
)

class ArtworkWithReferences(
    @Embedded val artwork: ArtworkEntity,
    @Relation(parentColumn = "artworkId", entityColumn = "artworkId") val references: List<ReferenceEntity>,
)

/** Everything that is saved, read or written in one transaction. */
class CatalogRows(
    val catalog: CatalogEntity,
    val artworks: List<ArtworkWithReferences>,
)

@Dao
abstract class CatalogDao {
    @Transaction
    open suspend fun read(): CatalogRows? = readCatalog()?.let { CatalogRows(it, readArtworks()) }

    /** All or nothing: artworks removed by the edge disappear, and an error leaves the old catalogue. */
    @Transaction
    open suspend fun replace(rows: CatalogRows) {
        deleteCatalog()
        deleteArtworks()
        insertCatalog(rows.catalog)
        insertArtworks(rows.artworks.map { it.artwork })
        insertReferences(rows.artworks.flatMap { it.references })
    }

    @Query("SELECT * FROM catalog")
    protected abstract suspend fun readCatalog(): CatalogEntity?

    @Transaction
    @Query("SELECT * FROM artwork ORDER BY sortOrder")
    protected abstract suspend fun readArtworks(): List<ArtworkWithReferences>

    @Query("DELETE FROM catalog")
    protected abstract suspend fun deleteCatalog()

    @Query("DELETE FROM artwork")
    protected abstract suspend fun deleteArtworks()

    @Insert
    protected abstract suspend fun insertCatalog(catalog: CatalogEntity)

    @Insert
    protected abstract suspend fun insertArtworks(artworks: List<ArtworkEntity>)

    @Insert
    protected abstract suspend fun insertReferences(references: List<ReferenceEntity>)
}

/** Copies of what the edge and the cloud have. */
@Database(
    entities = [CatalogEntity::class, ArtworkEntity::class, ReferenceEntity::class, NodeEntity::class],
    version = 3,
    exportSchema = false,
)
abstract class CatalogDatabase : RoomDatabase() {
    abstract fun catalog(): CatalogDao
    abstract fun nodes(): NodeDao
}
