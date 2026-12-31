"""Keep the itineraries equal to those of the cloud, after every synchronization of the catalogue."""

import asyncio
import logging

from ..cloud import CloudClient, CloudError
from ..logs import log
from .store import ItineraryStore


class ItinerarySynchronizer:
    def __init__(self, cloud: CloudClient, store: ItineraryStore) -> None:
        self._cloud = cloud
        self._store = store
        # Version sent to the cloud. None asks for all the itineraries.
        self._applied_version = store.current.version
        self._last_problem: str | None = None

    def ask_for_everything(self) -> None:
        """The cloud has forgotten this node: it may count the versions from the beginning again."""
        self._applied_version = None

    async def sync(self) -> None:
        """No problem leaves this method: the artworks matter more, and the next synchronization tries again."""
        try:
            await self._sync_once()
        except Exception as error:
            expected = isinstance(error, CloudError)
            reason = str(error) if expected else type(error).__name__
            # A cloud without itineraries gives the same answer every time: one line is enough.
            if reason != self._last_problem:
                log(
                    "itineraries_sync_failed",
                    logging.WARNING if expected else logging.ERROR,
                    exc_info=not expected,
                    reason=reason,
                    itineraries_version=self._store.current.version,
                )
            self._last_problem = reason
        else:
            if self._last_problem:
                log("itineraries_sync_recovered")
            self._last_problem = None

    async def _sync_once(self) -> None:
        answer = await self._cloud.sync_itineraries(self._applied_version)
        if answer.unchanged:
            return
        current = self._store.current
        if (answer.version, tuple(answer.itineraries)) != (current.version, current.items):
            await asyncio.to_thread(self._store.replace, answer.version, answer.itineraries)
            log("itineraries_applied", itineraries_version=answer.version, itineraries=len(answer.itineraries))
        self._applied_version = answer.version
