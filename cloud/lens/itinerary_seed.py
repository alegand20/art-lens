"""Install the reviewed Rome itineraries, then optionally prepare their references."""

import argparse
import json
from pathlib import Path

from . import itineraries, populate, sources
from .core import catalog, covers, publish, validate

ROME_NODE = {"center": {"lat": 41.8902, "lon": 12.4922}, "radius_m": 10000}


def _source(venue):
    return {
        "url": "https://www.wikidata.org/wiki/" + venue["stop_id"][3:] + "#P625",
        "title": "Wikidata · " + venue["name"],
    }


def prepare(store):
    definitions = populate.MANIFEST["itineraries"]
    itineraries.check(definitions)
    places = itineraries.venues(definitions)
    existing = catalog(store)["items"]
    missing = places.keys() - existing.keys() - populate.REVIEWED.keys()
    if missing:
        raise ValueError(f"Load the original Rome catalogue first: {sorted(missing)}")
    if any(
        not covers(ROME_NODE, stop["location"])
        for row in definitions
        for stop in row["stops"]
    ):
        raise ValueError("Stop outside the Rome node")
    additions = []
    for key, row in populate.REVIEWED.items():
        name = row["name"]
        if len(set(row["files"])) != 3 or len(row["files"]) != 3:
            raise ValueError("Expected three different reviewed images")
        venue = places[key]
        refs = [
            {
                "url": "https://www.wikidata.org/wiki/" + key[3:],
                "title": "Wikidata · " + name,
            },
            {"url": row["wikipedia"], "title": "Wikipedia · " + name},
        ]
        if venue["stop_id"] != key:
            refs.append(_source(venue))
        additions.append(
            validate(
                "Artwork",
                {
                    "artwork_id": key,
                    "name": name,
                    "type": row["type"],
                    "description": row["description"],
                    "location": venue["location"],
                    "verification_status": "verified",
                    "sources": refs,
                    "image": None,
                    "node_id": None,
                    "revision": 1,
                    "references": [],
                },
            )
        )
    cat = publish(store, additions, insert_only=True)
    if places.keys() - cat["items"].keys():
        raise ValueError(
            "Conflicting artwork identity. Check the catalogue before installing."
        )
    # Existing verified cards may have been recognized before their venue was known.
    located = []
    for key, venue in places.items():
        item = cat["items"][key]
        if item["verification_status"] == "verified" and item["location"] is None:
            refs = list(item["sources"])
            source = _source(venue)
            if not any(r["url"] == source["url"] for r in refs):
                refs.append(source)
            located.append(dict(item, location=venue["location"], sources=refs))
    if located:
        publish(store, located, locate=True)
    return itineraries.install(store, definitions)


def photos(store):
    """Retry only missing files for installed works. Never perform geographic discovery."""
    ids = itineraries.installed(store)
    if not ids:
        raise ValueError("Install the itineraries first")
    incomplete = []
    cat = catalog(store)
    for key in sorted(ids):
        item = cat["items"].get(key)
        if not item or item["verification_status"] != "verified":
            continue
        if len(item["references"]) < 3:
            try:
                populate.top_up(store, item, cat)
            except sources.ERRORS:
                pass
            cat = catalog(store)
            if len(cat["items"][key]["references"]) < 3:
                incomplete.append(key)
    return incomplete


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    target = parser.add_mutually_exclusive_group(required=True)
    target.add_argument("--local-db", type=Path)
    target.add_argument("--cloud", action="store_true")
    parser.add_argument("--photos", action="store_true")
    args = parser.parse_args()
    if args.cloud:
        from .runtime import backend

        store = backend()
    else:
        from .core import seed
        from .demo import LocalCatalog
        from .seed import ROME, ROOT

        store = LocalCatalog(args.local_db)
        if not args.photos and not catalog(store)["items"]:
            seed(store, ROOT, selection=ROME)
    if args.photos:
        incomplete = photos(store)
        if incomplete:
            raise SystemExit(f"Incomplete references, retry --photos: {incomplete}")
    else:
        prepare(store)
    print(json.dumps(itineraries.listing(store, None), ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
