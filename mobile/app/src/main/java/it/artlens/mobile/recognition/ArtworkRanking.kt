package it.artlens.mobile.recognition

/** An artwork with the vectors of its reference images, all made by the same model as the photo. */
class ArtworkVectors(val artworkId: String, val vectors: List<FloatArray>)

/** @property similarity cosine similarity with the closest reference image, at most 1. It is not a probability. */
data class CandidateScore(val artworkId: String, val similarity: Float)

/** Compares the photo with every reference. Artworks without references are left out. Best artwork first. */
fun rankArtworks(photo: FloatArray, artworks: List<ArtworkVectors>): List<CandidateScore> =
    artworks.filter { it.vectors.isNotEmpty() }
        .map { artwork -> CandidateScore(artwork.artworkId, artwork.vectors.maxOf { dot(photo, it) }) }
        .sortedByDescending { it.similarity }

/** It is the cosine similarity, because the vectors have length 1. */
private fun dot(a: FloatArray, b: FloatArray): Float {
    require(a.size == b.size) { "Vectors of ${a.size} and ${b.size} numbers come from different models" }
    var sum = 0f
    for (i in a.indices) sum += a[i] * b[i]
    return sum
}
