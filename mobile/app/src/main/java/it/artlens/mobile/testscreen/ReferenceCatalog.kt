package it.artlens.mobile.testscreen

import android.content.res.AssetManager
import it.artlens.mobile.recognition.ImageEmbedder
import org.json.JSONObject
import java.io.FileNotFoundException

class ReferenceImage(val file: String, val author: String, val license: String, val vector: FloatArray)

data class ReferenceArtwork(val artworkId: String, val name: String, val references: List<ReferenceImage>)

/**
 * TEST ONLY. Reads the photos bundled by tools/download_references.py and computes their vectors on
 * the phone. In the real app the edge computes them and the phone only downloads the result.
 */
class ReferenceCatalog(private val assets: AssetManager, private val embedder: ImageEmbedder) {

    /** Empty when the photos were not downloaded before building the app. */
    fun load(): List<ReferenceArtwork> {
        val manifest = try {
            read("manifest.json").decodeToString()
        } catch (_: FileNotFoundException) {
            return emptyList()
        }
        val artworks = JSONObject(manifest).getJSONArray("artworks")
        return List(artworks.length()) { i ->
            val artwork = artworks.getJSONObject(i)
            val references = artwork.getJSONArray("references")
            ReferenceArtwork(
                artworkId = artwork.getString("artwork_id"),
                name = artwork.getString("name"),
                references = List(references.length()) { j ->
                    val reference = references.getJSONObject(j)
                    val file = reference.getString("file")
                    ReferenceImage(
                        file = file,
                        author = reference.getString("author"),
                        license = reference.getString("license"),
                        vector = embedder.embed(embedder.preprocess(read(file))),
                    )
                },
            )
        }
    }

    private fun read(name: String): ByteArray = assets.open("$FOLDER/$name").use { it.readBytes() }

    private companion object {
        const val FOLDER = "reference_photos"
    }
}
