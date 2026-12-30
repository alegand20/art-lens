import asyncio
import time
from dataclasses import dataclass

from ..catalog.store import CatalogStore
from ..config import Settings
from ..logs import log
from ..vision.models import Models
from .metadata import RecognitionMetadata
from .ranking import Match, add_details, candidates, rank


class Busy(Exception):
    """Too many photos are waiting. Another node or the cloud will answer sooner."""


@dataclass(frozen=True)
class Recognition:
    # None: no artwork is similar enough.
    match: Match | None
    # Identifiers of the most similar artworks, from the best. A suggestion for the cloud.
    closest: tuple[str, ...]


class Recognizer:
    def __init__(self, settings: Settings, store: CatalogStore, models: Models) -> None:
        self._settings = settings
        self._store = store
        self._model = models.edge
        self._details = models.details
        self._pending = 0
        # One photo at a time: together they would not be faster, and the memory of the card is limited.
        self._turn = asyncio.Semaphore(1)

    async def recognize(self, photo: bytes, metadata: RecognitionMetadata) -> Recognition:
        """Raises `Busy` and `UnreadableImage`."""
        if self._pending >= self._settings.max_pending:
            raise Busy
        self._pending += 1
        arrival = time.perf_counter()
        try:
            async with self._turn:
                wait_ms = _ms_since(arrival)
                return await asyncio.to_thread(self._recognize, photo, metadata, wait_ms)
        finally:
            self._pending -= 1

    def _recognize(self, photo: bytes, metadata: RecognitionMetadata, wait_ms: float) -> Recognition:
        # Read once: a new version of the catalogue can arrive in the meantime.
        catalog = self._store.current
        start = time.perf_counter()
        embedding = self._model.embed(photo)
        model_ms = _ms_since(start)
        among = candidates(catalog, metadata, self._settings)
        matches = rank(catalog, among, embedding, self._settings)
        details_ms = None
        if self._details and matches:
            start = time.perf_counter()
            matches = self._look_closer(photo, matches)
            details_ms = _ms_since(start)
        best = matches[0] if matches else None
        recognized = best is not None and best.score >= self._min_score()
        log(
            "recognition",
            recognized=recognized,
            min_score=self._min_score(),
            model=self._model.version,
            details=self._details.version if self._details else None,
            mode=metadata.mode,
            candidates=len(among),
            best=[
                {
                    "artwork_id": match.artwork.artwork_id,
                    "name": match.artwork.name,
                    "similarity": round(match.similarity, 3),
                    "points": match.points,
                    "score": round(match.score, 2),
                }
                for match in matches[:2]
            ],
            wait_ms=wait_ms,
            model_ms=model_ms,
            details_ms=details_ms,
        )
        closest = tuple(match.artwork.artwork_id for match in matches[: self._settings.details_artworks])
        return Recognition(best if recognized else None, closest)

    def _look_closer(self, photo: bytes, matches: list[Match]) -> list[Match]:
        """Only the most similar artworks: the comparison of the details is much slower than that of the embeddings."""
        number = self._settings.details_artworks
        checked, others = matches[:number], matches[number:]
        # The same image can belong to two artworks: once is enough.
        hashes = dict.fromkeys(reference.sha256 for match in checked for reference in match.artwork.references)
        saved = self._store.points(hashes)
        counts = self._details.agreeing(self._details.points(photo), list(saved.values()))
        return add_details(checked, others, dict(zip(saved, counts, strict=True)), self._settings)

    def _min_score(self) -> float:
        thresholds = {"lightglue": self._settings.min_score_lightglue, "sift": self._settings.min_score_sift}
        return thresholds[self._details.method] if self._details else self._settings.min_score


def _ms_since(start: float) -> float:
    return round((time.perf_counter() - start) * 1000, 1)
