package it.artlens.mobile.orbtest

import android.content.res.AssetManager
import it.artlens.mobile.orb.ImagePreprocessor
import it.artlens.mobile.orb.OrbExtractor
import it.artlens.mobile.orb.OrbFeatures
import org.json.JSONObject
import java.io.FileNotFoundException

data class ReferenceImage(
    val file: String,
    val author: String,
    val license: String,
    val features: Map<OrbVariant, OrbFeatures>,
)

data class ReferenceArtwork(val artworkId: String, val name: String, val references: List<ReferenceImage>)

/**
 * TEST ONLY. Reads the photos bundled by tools/download_references.py and computes their features on
 * the phone. In the real app the edge computes them and the phone only downloads the result.
 */
class ReferenceCatalog(private val assets: AssetManager) {

    /** Empty when the photos were not downloaded before building the app. */
    fun load(): List<ReferenceArtwork> {
        val manifest = try {
            assets.open("$FOLDER/manifest.json").use { it.readBytes().decodeToString() }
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
                        features = extract(file),
                    )
                },
            )
        }
    }

    private fun extract(file: String): Map<OrbVariant, OrbFeatures> {
        val gray = ImagePreprocessor.preprocess(assets.open("$FOLDER/$file").use { it.readBytes() })
        return try {
            OrbVariant.entries.associateWith { OrbExtractor.extract(gray, it.maxFeatures) }
        } finally {
            gray.release()
        }
    }

    private companion object {
        const val FOLDER = "orb_references"
    }
}
