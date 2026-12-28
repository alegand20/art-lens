package it.artlens.mobile.nodes

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction

/** Last list received from the cloud, to find the edges also when the cloud does not answer. */
@Entity(tableName = "node")
data class NodeEntity(
    @PrimaryKey val nodeId: String,
    /** 0 is the one preferred by the cloud. */
    val sortOrder: Int,
    val lat: Double,
    val lon: Double,
    val radiusM: Double,
    val baseUrl: String,
)

@Dao
interface NodeDao {
    @Query("SELECT * FROM node ORDER BY sortOrder")
    suspend fun read(): List<NodeEntity>

    @Transaction
    suspend fun replace(nodes: List<NodeEntity>) {
        deleteAll()
        insert(nodes)
    }

    @Query("DELETE FROM node")
    suspend fun deleteAll()

    @Insert
    suspend fun insert(nodes: List<NodeEntity>)
}
