import asyncio
import time

from ..catalog.store import CatalogStore
from ..config import Settings
from ..logs import log
from ..vision.models import Embedder
from .metadata import RecognitionMetadata
from .ranking import Match, candidates, rank


class Busy(Exception):
    """Too many photos are waiting. Another node or the cloud will answer sooner."""


class Recognizer:
    def __init__(self, settings: Settings, store: CatalogStore, model: Embedder) -> None:
        self._settings = settings
        self._store = store
        self._model = model
        self._pending = 0
        # One photo at a time: together they would not be faster, and the memory of the card is limited.
        self._turn = asyncio.Semaphore(1)

    async def recognize(self, photo: bytes, metadata: RecognitionMetadata) -> Match | None:
        """The artwork in the photo, or None if no one is similar enough. Raises `Busy` and `UnreadableImage`."""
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

    def _recognize(self, photo: bytes, metadata: RecognitionMetadata, wait_ms: float) -> Match | None:
        # Read once: a new version of the catalogue can arrive in the meantime.
        catalog = self._store.current
        start = time.perf_counter()
        embedding = self._model.embed(photo)
        model_ms = _ms_since(start)
        among = candidates(catalog, metadata, self._settings)
        matches = rank(catalog, among, embedding, self._settings)
        best = matches[0] if matches else None
        recognized = best is not None and best.score >= self._settings.min_score
        log(
            "recognition",
            recognized=recognized,
            model=self._model.version,
            mode=metadata.mode,
            candidates=len(among),
            best=[
                {"artwork_id": m.artwork.artwork_id, "similarity": round(m.similarity, 3), "score": round(m.score, 2)}
                for m in matches[:2]
            ],
            wait_ms=wait_ms,
            model_ms=model_ms,
        )
        return best if recognized else None


def _ms_since(start: float) -> float:
    return round((time.perf_counter() - start) * 1000, 1)
