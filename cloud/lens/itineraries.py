"""Shared itineraries. Persist place data, artwork IDs and version counters only."""

import hashlib
import json

from .core import ITINERARIES, Problem, covers, distance, validate


def _digest(value):
    return hashlib.sha256(json.dumps(value, sort_keys=True).encode()).hexdigest()


def _render(definition, items):
    stops = []
    image = None
    for place in definition["stops"]:
        cards = []
        for key in place["artwork_ids"]:
            a = items.get(key)
            if not a or a["verification_status"] != "verified":
                continue
            cards.append(
                dict(a, location=a["location"] or place["location"], references=[])
            )
            image = image or a["image"]
        if cards:
            stops.append(
                {
                    "stop_id": place["stop_id"],
                    "name": place["name"],
                    "location": place["location"],
                    "artworks": cards,
                }
            )
    if not stops:
        return None
    center = {
        k: sum(s["location"][k] for s in stops) / len(stops) for k in ("lat", "lon")
    }
    return dict(definition, stops=stops, center=center, image=image)


def _refresh(store, *, definitions=None, node_id=None, applied=None):
    """Read the catalogue and advance counters in the same transaction across replicas."""

    def update(old, cat):
        state = old or {"definitions": [], "revisions": {}, "nodes": {}}
        changed = False
        if definitions is not None and definitions != state["definitions"]:
            state["definitions"] = definitions
            changed = True
        rows = []
        revisions = state["revisions"]
        for definition in state["definitions"]:
            key = definition["itinerary_id"]
            row = _render(definition, cat["items"])
            if not row:
                continue
            digest = _digest(row)
            previous = revisions.get(key, {})
            if previous.get("digest") != digest:
                revisions[key] = {
                    "digest": digest,
                    "revision": previous.get("revision", 0) + 1,
                }
                changed = True
            row["revision"] = revisions[key]["revision"]
            rows.append(row)
        # Keep the counter across deletion and restoration, even for an identical card.
        missing = revisions.keys() - {row["itinerary_id"] for row in rows}
        for key in missing:
            if revisions[key].pop("digest", None):
                changed = True
        result = rows
        if node_id is not None:
            node = next((n for n in cat["nodes"] if n["node_id"] == node_id), None)
            if not node:
                raise Problem(404)
            if not node["enabled"]:
                raise Problem(403)
            visible = [
                r for r in rows if all(covers(node, s["location"]) for s in r["stops"])
            ]
            digest = _digest(visible)
            previous = state["nodes"].get(node_id, {})
            counter = previous.get("counter", 0)
            if digest != previous.get("digest") and (visible or previous):
                counter += 1
                state["nodes"][node_id] = {"digest": digest, "counter": counter}
                changed = True
            # OpenAPI reserves zero for an empty replica. Never reuse a positive version.
            version = counter if visible else 0
            same = applied == version
            result = {
                "node_id": node_id,
                "itineraries_version": version,
                "unchanged": same,
                "itineraries": [] if same else visible,
            }
        return state if changed else None, result

    return store.atomic(ITINERARIES, update, read_catalog=True)


def venues(definitions):
    return {
        key: stop
        for row in definitions
        for stop in row["stops"]
        for key in stop["artwork_ids"]
    }


def installed(store):
    return set(venues((store.get(ITINERARIES) or {}).get("definitions", [])))


def check(definitions):
    """Reject invalid definitions before publishing any cards or advancing versions."""
    if len({r["itinerary_id"] for r in definitions}) != len(definitions):
        raise ValueError("Duplicate itinerary")
    for row in definitions:
        if set(row) != {"itinerary_id", "title", "area_name", "stops"}:
            raise ValueError("Unexpected itinerary fields")
        stops = row["stops"]
        if not 1 <= len(stops) <= 10 or len({s["stop_id"] for s in stops}) != len(
            stops
        ):
            raise ValueError("Invalid or repeated stop")
        ids = [k for s in stops for k in s["artwork_ids"]]
        if len(set(ids)) != len(ids):
            raise ValueError("Repeated artwork")
        validate(
            "ItineraryInfo",
            dict(row, center=stops[0]["location"], image=None, revision=1),
        )
        for place in stops:
            if set(place) != {"stop_id", "name", "location", "artwork_ids"} or set(
                place["location"]
            ) != {"lat", "lon"}:
                raise ValueError("Unexpected stop fields")
            validate("Point", place["location"])
            if (
                not 1 <= len(place["artwork_ids"]) <= 5
                or not isinstance(place["name"], str)
                or not place["name"].strip()
            ):
                raise ValueError("Invalid place")
            for key in [place["stop_id"], *place["artwork_ids"]]:
                validate("ArtworkId", key)


def install(store, definitions):
    check(definitions)
    return _refresh(
        store, definitions=sorted(definitions, key=lambda r: r["itinerary_id"])
    )


def listing(store, point):
    def order(row):
        return (
            distance(point, row["center"]) if point else 0,
            row["title"].casefold(),
            row["itinerary_id"],
        )

    summaries = []
    for row in sorted(_refresh(store), key=order)[:50]:
        stops = row.pop("stops")
        summaries.append(
            dict(
                row,
                stop_count=len(stops),
                artwork_count=sum(len(s["artworks"]) for s in stops),
            )
        )
    return {"itineraries": summaries}


def detail(store, key):
    for row in _refresh(store):
        if row["itinerary_id"] == key:
            return row
    raise Problem(404)


def sync(store, key, applied):
    return _refresh(store, node_id=key, applied=applied)
