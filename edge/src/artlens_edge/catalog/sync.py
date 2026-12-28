"""Keep the local catalogue equal to the one of the cloud."""

import asyncio
import logging
import time

from ..cloud import CloudClient, CloudError, NodeNotRegistered
from ..logs import log
from ..vision.images import UnreadableImage
from .models import SyncAnswer
from .store import CatalogStore, references_of

# 1 = CPU only. The hardware check arrives with the recognition model.
_COMPUTE_LEVEL = 1


class Synchronizer:
    def __init__(self, cloud: CloudClient, store: CatalogStore, interval_s: float) -> None:
        self._cloud = cloud
        self._store = store
        self._interval_s = interval_s
        self._registered = False
        # Version sent to the cloud. None asks for the full catalogue.
        self._applied_version = store.current.version

    async def run(self) -> None:
        """Work until cancelled. No problem stops it: the node goes on with the catalogue that it has."""
        failures = 0
        while True:
            try:
                await self.sync_once()
            except Exception as error:
                failures += 1
                delay_s = min(self._interval_s, 2**failures)
                # A `CloudError` is expected and explains itself; anything else needs the traceback.
                expected = isinstance(error, CloudError)
                log(
                    "sync_failed",
                    logging.WARNING if expected else logging.ERROR,
                    exc_info=not expected,
                    reason=str(error) if expected else type(error).__name__,
                    catalog_version=self._store.current.version,
                    retry_in_s=delay_s,
                )
            else:
                if failures:
                    log("sync_recovered", after_failures=failures)
                failures = 0
                delay_s = self._interval_s
            await asyncio.sleep(delay_s)

    async def sync_once(self) -> None:
        """Register if needed, ask for news and apply them."""
        if not self._registered:
            await self._register()
        try:
            answer = await self._cloud.sync(self._applied_version)
        except NodeNotRegistered:
            self._registered = False
            # The cloud has forgotten this node, so it may count the versions from the beginning again:
            # ask for the full catalogue instead of comparing numbers.
            self._applied_version = None
            await self._register()
            answer = await self._cloud.sync(None)

        if answer.unchanged:
            return
        current = self._store.current
        # An empty node receives the same empty list every time.
        if (answer.catalog_version, tuple(answer.artworks)) != (current.version, current.artworks):
            await self._apply(answer)
        self._applied_version = answer.catalog_version

    async def _register(self) -> None:
        await self._cloud.register(_COMPUTE_LEVEL)
        self._registered = True
        log("node_registered", compute_level=_COMPUTE_LEVEL)

    async def _apply(self, answer: SyncAnswer) -> None:
        """Prepare everything first. If something fails, the previous version stays in use."""
        downloaded = 0
        for reference in references_of(answer.artworks):
            path = self._store.image_path(reference.sha256)
            # Images already here are kept, also those of an attempt that failed halfway.
            if not path.is_file():
                await self._cloud.download(reference.asset_path, reference.sha256, path)
                downloaded += 1
        start = time.perf_counter()
        try:
            catalog = await asyncio.to_thread(self._store.prepare, answer.catalog_version, answer.artworks)
        except UnreadableImage as error:
            raise CloudError(f"invalid catalogue, image {error}") from None
        preparation_ms = round((time.perf_counter() - start) * 1000)

        previous = {artwork.artwork_id for artwork in self._store.current.artworks}
        received = {artwork.artwork_id for artwork in catalog.artworks}
        await asyncio.to_thread(self._store.activate, catalog)
        log(
            "catalog_applied",
            catalog_version=catalog.version,
            artworks=len(received),
            added=len(received - previous),
            removed=len(previous - received),
            downloaded_images=downloaded,
            preparation_ms=preparation_ms,
        )
