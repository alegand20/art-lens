"""The catalogue on disk. A new version replaces the old one completely or not at all."""

import logging
import sqlite3
from collections.abc import Callable, Iterable, Iterator, Mapping
from contextlib import closing
from dataclasses import dataclass, field
from pathlib import Path

import numpy as np
from pydantic import ValidationError

from ..logs import log
from ..vision.images import UnreadableImage
from ..vision.models import Models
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
-- Everything computed from an image, also the points for the detail check. `version` is the recipe.
CREATE TABLE IF NOT EXISTS embeddings (
    version TEXT NOT NULL,
    sha256 TEXT NOT NULL,
    embedding BLOB NOT NULL,
    PRIMARY KEY (version, sha256)
);
"""


def references_of(artworks: Iterable[Artwork]) -> Iterator[Reference]:
    for artwork in artworks:
        yield from artwork.references


@dataclass(frozen=True)
class Catalog:
    """One version of the catalogue, ready to use. It never changes: a new version is a new object."""

    version: int | None = None  # None: nothing received yet.
    artworks: tuple[Artwork, ...] = ()
    # For the phone: one embedding for every image, by hash.
    phone_embeddings: Mapping[str, bytes] = field(default_factory=dict, repr=False)
    # For the edge: one row for every image, in the order of `references()`, and the artwork of every row.
    edge_embeddings: np.ndarray = field(default_factory=lambda: np.empty((0, 0), "<f4"), repr=False, compare=False)
    edge_owners: np.ndarray = field(default_factory=lambda: np.empty(0, int), repr=False, compare=False)

    def references(self) -> Iterator[Reference]:
        return references_of(self.artworks)


class CatalogStore:
    def __init__(self, folder: Path, node_id: str, cloud_url: str, models: Models) -> None:
        self._database = folder / "catalog.db"
        self._images = folder / "images"
        self._node_id = node_id
        self._cloud_url = cloud_url
        self.models = models
        self._images.mkdir(parents=True, exist_ok=True)
        with closing(sqlite3.connect(self._database)) as db:
            db.executescript(_SCHEMA)
        # Whoever needs the catalogue reads it once and works on that object, even if a new version arrives.
        self.current = self._load()

    def image_path(self, sha256: str) -> Path:
        """The name is the hash of the content: a changed image is a new file and never replaces one in use."""
        return self._images / f"{sha256}.jpg"

    def prepare(self, version: int, artworks: Iterable[Artwork]) -> Catalog:
        """Compute what is missing. All the images must already be on disk. Raises `UnreadableImage`.

        Every result is saved at once: an attempt that stops halfway does not start again from zero.
        """
        artworks = tuple(artworks)
        references = list(references_of(artworks))
        with closing(sqlite3.connect(self._database)) as db:
            saved = set(db.execute("SELECT version, sha256 FROM embeddings"))
            for reference in references:
                for recipe, compute in self._recipes().items():
                    if (recipe, reference.sha256) in saved:
                        continue
                    try:
                        result = compute(self.image_path(reference.sha256).read_bytes())
                    except UnreadableImage as error:
                        raise UnreadableImage(f"{reference.image_id}: {error}") from None
                    with db:
                        db.execute("INSERT INTO embeddings VALUES (?, ?, ?)", (recipe, reference.sha256, result))
                    saved.add((recipe, reference.sha256))
                    # PyTorch keeps memory for every size of picture, and here almost all the sizes are different.
                    self.models.release_memory()
            query = "SELECT sha256, embedding FROM embeddings WHERE version = ?"
            phone, edge = (
                dict(db.execute(query, (model.version,))) for model in (self.models.phone, self.models.edge)
            )
        rows = [np.frombuffer(edge[reference.sha256], "<f4") for reference in references]
        return Catalog(
            version,
            artworks,
            phone_embeddings={reference.sha256: phone[reference.sha256] for reference in references},
            edge_embeddings=np.stack(rows) if rows else np.empty((0, 0), "<f4"),
            edge_owners=np.array([n for n, artwork in enumerate(artworks) for _ in artwork.references], int),
        )

    def points(self, hashes: Iterable[str]) -> dict[str, bytes]:
        """The points for the detail check, by hash of the image. They stay on disk because they are big.

        Those of an image that has just left the catalogue are not there any more.
        """
        query = "SELECT sha256, embedding FROM embeddings WHERE version = ? AND sha256 = ?"
        with closing(sqlite3.connect(self._database)) as db:
            rows = [db.execute(query, (self.models.details.version, name)).fetchone() for name in hashes]
        return dict(row for row in rows if row)

    def _recipes(self) -> dict[str, Callable[[bytes], bytes]]:
        """What must be computed from every image, by version."""
        models = self.models
        recipes = {models.phone.version: models.phone.embed, models.edge.version: models.edge.embed}
        return recipes | ({models.details.version: models.details.points} if models.details else {})

    def activate(self, catalog: Catalog) -> None:
        """Replace the whole catalogue with one that comes from `prepare`."""
        cards = [(position, artwork.model_dump_json()) for position, artwork in enumerate(catalog.artworks)]
        with closing(sqlite3.connect(self._database)) as db, db:  # One transaction: all or nothing.
            db.execute("DELETE FROM artworks")
            db.executemany("INSERT INTO artworks VALUES (?, ?)", cards)
            db.execute(
                "INSERT OR REPLACE INTO catalog VALUES (1, ?, ?, ?)", (self._node_id, self._cloud_url, catalog.version)
            )
        self.current = catalog
        self._remove_unused()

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
            artworks = [Artwork.model_validate_json(card) for (card,) in cards]
        except ValidationError:
            return self._discard("the cards are not readable")
        if not all(self.image_path(reference.sha256).is_file() for reference in references_of(artworks)):
            return self._discard("some images are missing")
        # The embeddings are already saved, unless the recipe has changed since the last start.
        try:
            catalog = self.prepare(version, artworks)
        except UnreadableImage:
            return self._discard("some images are not readable")
        log("local_catalog_loaded", catalog_version=version, artworks=len(catalog.artworks))
        return catalog

    def _discard(self, reason: str) -> Catalog:
        """Start empty: the next synchronization downloads everything that is missing."""
        log("local_catalog_ignored", logging.WARNING, reason=reason)
        return Catalog()

    def _remove_unused(self) -> None:
        used = {reference.sha256 for reference in self.current.references()}
        for path in self._images.iterdir():
            if path.suffix != ".jpg" or path.stem not in used:
                path.unlink(missing_ok=True)
        versions = self._recipes().keys()
        with closing(sqlite3.connect(self._database)) as db, db:
            rows = db.execute("SELECT version, sha256 FROM embeddings").fetchall()
            unused = [row for row in rows if row[0] not in versions or row[1] not in used]
            db.executemany("DELETE FROM embeddings WHERE version = ? AND sha256 = ?", unused)
