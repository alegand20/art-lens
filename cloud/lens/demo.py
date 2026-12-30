"""Isolated test application. Excluded from the production image."""

import hashlib
import json
import os
import sqlite3
from contextlib import closing
from pathlib import Path

from .api import create
from .core import (
    BASE,
    CATALOG,
    ITINERARIES,
    Memory,
    catalog,
    empty_catalog,
    publish,
    seed,
)
from .seed import ROME, ROOT


class LocalCatalog(Memory):
    """Share catalogue, itineraries and JPEGs with local preparation commands."""

    def __init__(self, path):
        super().__init__()
        self.path = path
        with closing(sqlite3.connect(path)) as db:
            db.execute(
                "CREATE TABLE IF NOT EXISTS cache (key TEXT PRIMARY KEY, data BLOB NOT NULL)"
            )

    def get(self, key):
        if key not in (CATALOG, ITINERARIES):
            return super().get(key)
        with closing(sqlite3.connect(self.path)) as db:
            row = db.execute("SELECT data FROM cache WHERE key=?", (key,)).fetchone()
            return json.loads(row[0]) if row else None

    def atomic(self, key, fn, *, read_catalog=False):
        if key not in (CATALOG, ITINERARIES):
            return super().atomic(key, fn, read_catalog=read_catalog)
        with closing(sqlite3.connect(self.path)) as db, db:
            db.execute("BEGIN IMMEDIATE")
            row = db.execute("SELECT data FROM cache WHERE key=?", (key,)).fetchone()
            old = json.loads(row[0]) if row else None
            if read_catalog:
                cat = db.execute(
                    "SELECT data FROM cache WHERE key=?", (CATALOG,)
                ).fetchone()
                data, result = fn(old, json.loads(cat[0]) if cat else empty_catalog())
            else:
                data, result = fn(old)
            if data is not None:
                db.execute(
                    "INSERT OR REPLACE INTO cache VALUES (?,?)", (key, json.dumps(data))
                )
            return result

    def upload(self, key, raw):
        with closing(sqlite3.connect(self.path)) as db, db:
            db.execute("INSERT OR IGNORE INTO cache VALUES (?,?)", (key, raw))

    def download(self, key):
        with closing(sqlite3.connect(self.path)) as db:
            return db.execute("SELECT data FROM cache WHERE key=?", (key,)).fetchone()[
                0
            ]


def fixture(name):
    return json.loads((BASE / "fixtures" / (name + ".json")).read_text())


def demo():
    if os.getenv("K_SERVICE"):
        raise RuntimeError("Local tests only")
    path = os.getenv("DEMO_DB")
    store = LocalCatalog(Path(path)) if path else Memory()
    outcome = os.getenv("MOCK_RESULT", "unknown")
    if outcome == "discovery" and path:
        raise RuntimeError("Discovery fixture needs an isolated in-memory catalog")
    if not catalog(store)["items"]:
        seed(store, ROOT, selection=ROME)
    if outcome == "discovery":
        cat = catalog(store)
        discovery = cat["items"].pop("wd:Q185382")
        store.put(CATALOG, cat)

    def synthetic(meta, photo, db):
        if outcome == "discovery":
            if discovery["artwork_id"] in meta.get("excluded_ids", []):
                return "unknown", None, "synthetic_excluded"
            current = publish(db, [discovery])["items"][discovery["artwork_id"]]
            return "recognized", dict(current, references=[]), "synthetic_discovery"
        if outcome not in ("unknown", "recognized", "uncertain"):
            raise ValueError
        example = fixture("recognition_" + outcome)
        return outcome, example["artwork"], "synthetic_fixture"

    tokens = json.loads(
        os.getenv(
            "DEMO_NODES",
            '{"rome":"demo-node","rome-2":"demo-backup","singapore":"demo-asia"}',
        )
    )
    if len(set(tokens.values())) != len(tokens):
        raise ValueError("Distinct demo tokens required")
    return create(
        store,
        {"demo-user": "alice", "demo-other": "bob"}.get,
        {k: hashlib.sha256(v.encode()).hexdigest() for k, v in tokens.items()},
        synthetic,
    )
