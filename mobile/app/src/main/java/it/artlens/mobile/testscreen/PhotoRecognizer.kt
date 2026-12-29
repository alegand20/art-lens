package it.artlens.mobile.testscreen

import android.graphics.Bitmap
import it.artlens.mobile.catalog.ArtworkCardDto
import it.artlens.mobile.catalog.LocalCatalog
import it.artlens.mobile.recognition.ImageEmbedder
import it.artlens.mobile.recognition.LocalDecision
import it.artlens.mobile.recognition.RecognitionDecision
import it.artlens.mobile.recognition.rankArtworks
import it.artlens.mobile.search.ArtworkName
import kotlin.time.Duration
import kotlin.time.measureTimedValue

data class RankedArtwork(val artworkId: String, val name: String, val similarity: Float)

/**
 * @property bestCard card of the first artwork of [ranking], for the history.
 * @property mock true when the catalogue comes from a mock.
 */
data class PhotoReport(
    val ranking: List<RankedArtwork>,
    val decision: LocalDecision,
    val openTime: Duration,
    val embedTime: Duration,
    val compareTime: Duration,
    val bestCard: ArtworkCardDto? = null,
    val mock: Boolean = false,
) {
    val totalTime: Duration get() = openTime + embedTime + compareTime

    /** Null when the phone is not sure. */
    val recognized: ArtworkName?
        get() = (decision as? LocalDecision.Recognized)?.let { ArtworkName(it.artworkId, ranking.first().name) }

    /** It passes the thresholds, but the right artwork may be missing from the list. Never shown as recognized. */
    val proposal: ArtworkName?
        get() = ranking.firstOrNull()
            ?.takeIf { decision == LocalDecision.AskEdge(LocalDecision.Reason.INCOMPLETE_LIST) }
            ?.let { ArtworkName(it.artworkId, it.name) }
}

/** Runs the local recognition on one photo and measures every step. */
class PhotoRecognizer(private val embedder: ImageEmbedder) {

    /** @param decodeTime how long it took to open the photo. */
    fun recognize(photo: Bitmap, decodeTime: Duration, catalog: LocalCatalog): PhotoReport {
        val names = catalog.cards.associate { it.artworkId to it.name }
        val input = measureTimedValue { embedder.preprocess(photo) }
        val vector = measureTimedValue { embedder.embed(input.value) }
        val ranking = measureTimedValue { rankArtworks(vector.value, catalog.vectors) }
        return PhotoReport(
            ranking = ranking.value.map { RankedArtwork(it.artworkId, names.getValue(it.artworkId), it.similarity) },
            decision = RecognitionDecision().decide(ranking.value, catalog.isComplete),
            openTime = decodeTime + input.duration,
            embedTime = vector.duration,
            compareTime = ranking.duration,
            bestCard = ranking.value.firstOrNull()?.let { best -> catalog.cards.find { it.artworkId == best.artworkId } }?.toCard(),
            mock = catalog.isMock,
        )
    }
}
