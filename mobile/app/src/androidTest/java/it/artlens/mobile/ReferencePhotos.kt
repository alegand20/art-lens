package it.artlens.mobile

import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import java.io.FileNotFoundException

class ReferencePhotos(val artworkId: String, val name: String, val photos: List<ByteArray>)

/** Photos of tools/download_references.py, bundled only in the tests. Empty when they were not downloaded. */
fun loadReferencePhotos(): List<ReferencePhotos> {
    val assets = InstrumentationRegistry.getInstrumentation().context.assets
    fun read(name: String) = assets.open("reference_photos/$name").use { it.readBytes() }
    val manifest = try {
        read("manifest.json").decodeToString()
    } catch (_: FileNotFoundException) {
        return emptyList()
    }
    val artworks = JSONObject(manifest).getJSONArray("artworks")
    return List(artworks.length()) { i ->
        val artwork = artworks.getJSONObject(i)
        val references = artwork.getJSONArray("references")
        ReferencePhotos(
            artworkId = artwork.getString("artwork_id"),
            name = artwork.getString("name"),
            photos = List(references.length()) { j -> read(references.getJSONObject(j).getString("file")) },
        )
    }
}
