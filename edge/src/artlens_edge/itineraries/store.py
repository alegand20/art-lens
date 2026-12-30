"""The itineraries on disk, next to the catalogue. A new version replaces the old one completely or not at all."""

import logging
import sqlite3
from collections.abc import Iterable
from contextlib import closing
from dataclasses import dataclass
from pathlib import Path

from pydantic import TypeAdapter, ValidationError

from ..logs import log
from .models import Itinerary

# One row with everything: it can only be replaced as a whole.
_SCHEMA = """
CREATE TABLE IF NOT EXISTS itineraries (
    id INTEGER PRIMARY KEY CHECK (id = 1),
    node_id TEXT NOT NULL,
    cloud_url TEXT NOT NULL,
    version INTEGER NOT NULL,
    itineraries TEXT NOT NULL
);
"""
_FORMAT = TypeAdapter(tuple[Itinerary, ...])


@dataclass(frozen=True)
class Itineraries:
    """One version. It never changes: a new version is a new object."""

    version: int | None = None  # None: nothing received yet.
    items: tuple[Itinerary, ...] = ()


class ItineraryStore:
    def __init__(self, folder: Path, node_id: str, cloud_url: str) -> None:
        self._database = folder / "catalog.db"
        self._node_id = node_id
        self._cloud_url = cloud_url
        with closing(sqlite3.connect(self._database)) as db:
            db.executescript(_SCHEMA)
        self.current = self._load()

    def replace(self, version: int, items: Iterable[Itinerary]) -> None:
        new = Itineraries(version, tuple(items))
        row = (self._node_id, self._cloud_url, version, _FORMAT.dump_json(new.items).decode())
        with closing(sqlite3.connect(self._database)) as db, db:
            db.execute("INSERT OR REPLACE INTO itineraries VALUES (1, ?, ?, ?, ?)", row)
        self.current = new

    def _load(self) -> Itineraries:
        with closing(sqlite3.connect(self._database)) as db:
            row = db.execute("SELECT node_id, cloud_url, version, itineraries FROM itineraries").fetchone()
        if row is None:
            return Itineraries()
        node_id, cloud_url, version, text = row
        if (node_id, cloud_url) != (self._node_id, self._cloud_url):
            # As for the catalogue: the version numbers of another node or of another cloud mean nothing here.
            return self._discard("they belong to another node or to another cloud")
        try:
            items = _FORMAT.validate_json(text)
        except ValidationError:
            return self._discard("they are not readable")
        log("local_itineraries_loaded", itineraries_version=version, itineraries=len(items))
        return Itineraries(version, items)

    def _discard(self, reason: str) -> Itineraries:
        """Start empty: the next synchronization asks for everything."""
        log("local_itineraries_ignored", logging.WARNING, reason=reason)
        return Itineraries()
