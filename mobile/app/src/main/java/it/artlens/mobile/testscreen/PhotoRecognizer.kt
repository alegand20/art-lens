package it.artlens.mobile.testscreen

import it.artlens.mobile.recognition.ArtworkVectors
import it.artlens.mobile.recognition.ImageEmbedder
import it.artlens.mobile.recognition.LocalDecision
import it.artlens.mobile.recognition.RecognitionDecision
import it.artlens.mobile.recognition.rankArtworks
import kotlin.time.Duration
import kotlin.time.measureTimedValue

data class RankedArtwork(val artworkId: String, val name: String, val similarity: Float)

data class PhotoReport(
    val ranking: List<RankedArtwork>,
    val decision: LocalDecision,
    val openTime: Duration,
    val embedTime: Duration,
    val compareTime: Duration,
) {
    val totalTime: Duration get() = openTime + embedTime + compareTime
}

/** Runs the local recognition on one photo and measures every step. */
class PhotoRecognizer(private val embedder: ImageEmbedder, catalog: List<ReferenceArtwork>) {
    private val names = catalog.associate { it.artworkId to it.name }
    private val vectors = catalog.map { artwork ->
        ArtworkVectors(artwork.artworkId, artwork.references.map { it.vector })
    }

    fun recognize(photo: ByteArray): PhotoReport {
        val input = measureTimedValue { embedder.preprocess(photo) }
        val vector = measureTimedValue { embedder.embed(input.value) }
        val ranking = measureTimedValue { rankArtworks(vector.value, vectors) }
        return PhotoReport(
            ranking = ranking.value.map { RankedArtwork(it.artworkId, names.getValue(it.artworkId), it.similarity) },
            decision = RecognitionDecision().decide(ranking.value),
            openTime = input.duration,
            embedTime = vector.duration,
            compareTime = ranking.duration,
        )
    }
}
