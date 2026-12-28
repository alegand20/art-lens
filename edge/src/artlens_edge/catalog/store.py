"""The catalogue on disk. A new version replaces the old one completely or not at all."""

import logging
import sqlite3
from collections.abc import Iterator
from contextlib import closing
from dataclasses import dataclass
from pathlib import Path

from pydantic import ValidationError

from ..logs import log
from .models import Artwork, Reference

_SCHEMA = """
CREATE TABLE IF NOT EXISTS catalog (
    id INTEGER PRIMARY KEY CHECK (id = 1),
    node_id TEXT NOT NULL,
    cloud_url TEXT NOT NULL,
    version INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS artworks (
    position INTEGER PRIMARY KEY,
    card TEXT NOT NULL
);
"""


@dataclass(frozen=True)
class Catalog:
    """One version of the catalogue. It never changes: a new version is a new object."""

    version: int | None = None  # None: nothing received yet.
    artworks: tuple[Artwork, ...] = ()

    def references(self) -> Iterator[Reference]:
        for artwork in self.artworks:
            yield from artwork.references


class CatalogStore:
    def __init__(self, folder: Path, node_id: str, cloud_url: str) -> None:
        self._database = folder / "catalog.db"
        self._images = folder / "images"
        self._node_id = node_id
        self._cloud_url = cloud_url
        self._images.mkdir(parents=True, exist_ok=True)
        with closing(sqlite3.connect(self._database)) as db:
            db.executescript(_SCHEMA)
        # Whoever needs the catalogue reads it once and works on that object, even if a new version arrives.
        self.current = self._load()

    def image_path(self, sha256: str) -> Path:
        """The name is the hash of the content: a changed image is a new file and never replaces one in use."""
        return self._images / f"{sha256}.jpg"

    def activate(self, catalog: Catalog) -> None:
        """Replace the whole catalogue. All its images must already be on disk."""
        cards = [(position, artwork.model_dump_json()) for position, artwork in enumerate(catalog.artworks)]
        with closing(sqlite3.connect(self._database)) as db, db:  # One transaction: all or nothing.
            db.execute("DELETE FROM artworks")
            db.executemany("INSERT INTO artworks VALUES (?, ?)", cards)
            db.execute(
                "INSERT OR REPLACE INTO catalog VALUES (1, ?, ?, ?)", (self._node_id, self._cloud_url, catalog.version)
            )
        self.current = catalog
        self._remove_unused_images()

    def _load(self) -> Catalog:
        with closing(sqlite3.connect(self._database)) as db:
            row = db.execute("SELECT node_id, cloud_url, version FROM catalog").fetchone()
            cards = db.execute("SELECT card FROM artworks ORDER BY position").fetchall()
        if row is None:
            return Catalog()

        node_id, cloud_url, version = row
        if (node_id, cloud_url) != (self._node_id, self._cloud_url):
            # The version numbers of another node or of another cloud mean nothing here.
            return self._discard("it belongs to another node or to another cloud")
        try:
            catalog = Catalog(version, tuple(Artwork.model_validate_json(card) for (card,) in cards))
        except ValidationError:
            return self._discard("the cards are not readable")
        if not all(self.image_path(reference.sha256).is_file() for reference in catalog.references()):
            return self._discard("some images are missing")
        log("local_catalog_loaded", catalog_version=version, artworks=len(catalog.artworks))
        return catalog

    def _discard(self, reason: str) -> Catalog:
        """Start empty: the next synchronization downloads everything that is missing."""
        log("local_catalog_ignored", logging.WARNING, reason=reason)
        return Catalog()

    def _remove_unused_images(self) -> None:
        used = {self.image_path(reference.sha256) for reference in self.current.references()}
        for path in self._images.iterdir():
            if path not in used:
                path.unlink(missing_ok=True)
