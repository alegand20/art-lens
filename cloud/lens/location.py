"""Best-effort Wikidata geolocation. No user coordinates or model calls."""

import math
import re
from datetime import datetime, timezone

# Concrete venues and rooms. P276 can also point to a city or an entire country.
_VENUES = {
    "Q33506",  # museum
    "Q207694",  # art museum
    "Q16970",  # church building
    "Q108325",  # chapel
    "Q41176",  # building
    "Q16560",  # palace
    "Q180516",  # room
}
_PLACE_NAME = re.compile(
    r"\b(museo|musei|museum|musée|pinacoteca|galleria|gallery|palazzo|palace|"
    r"cappella|chapel|chiesa|church|basilica|cathedral|cattedrale|duomo|abbazia|"
    r"monastero|biblioteca|library|castello|castle|santuario|sala|room)\b",
    re.IGNORECASE,
)


def _date(value, end):
    """Use the conservative boundary for a year/month with no exact day."""
    stamp = value["datavalue"]["value"]
    match = re.match(r"^([+-])(\d+)-(\d\d)-(\d\d)T", stamp["time"])
    if not match or stamp["precision"] < 9:
        raise ValueError("Unusable date")
    sign, year, month, day = match.groups()
    return (
        int(sign + year),
        int(month) if stamp["precision"] >= 10 else (1 if end else 12),
        int(day) if stamp["precision"] >= 11 else (1 if end else 31),
    )


def _current(data, prop):
    now = datetime.now(timezone.utc)
    today = (now.year, now.month, now.day)
    rows = []
    for claim in data.get("claims", {}).get(prop, []):
        rank = claim.get("rank", "normal")
        q = claim.get("qualifiers", {})
        if rank == "deprecated" or "P585" in q:
            continue
        if any(_date(v, False) > today for v in q.get("P580", [])):
            continue
        if any(_date(v, True) <= today for v in q.get("P582", [])):
            continue
        value = claim["mainsnak"].get("datavalue", {}).get("value")
        rows.append((rank, value))
    preferred = [v for rank, v in rows if rank == "preferred"]
    return preferred or [v for _, v in rows]


def _number(value):
    return type(value) in (float, int) and math.isfinite(value)


def direct(data):
    """Return one unambiguous terrestrial point and whether precision is inferred."""
    points = {}
    for value in _current(data, "P625"):
        if not value or not value.get("globe", "").endswith("/Q2"):
            continue
        lat, lon = value.get("latitude"), value.get("longitude")
        if not (_number(lat) and _number(lon) and abs(lat) <= 90 and abs(lon) <= 180):
            continue
        if lat == lon == 0:
            continue
        precision = value.get("precision")
        if precision is None:
            # Resolution is only a heuristic. Never override stated coarse precision.
            if any(abs(round(n, 3) - n) < 1e-9 for n in (lat, lon)):
                continue
        elif not _number(precision) or not 0 < precision <= 0.001:
            continue
        key = (lat, lon)
        points[key] = points.get(key, True) and precision is None
    if len(points) != 1:
        return None, False
    (lat, lon), estimated = next(iter(points.items()))
    return {"lat": lat, "lon": lon}, estimated


def _venue_name(data):
    labels = data.get("labels", {})
    names = [labels.get(lang, {}).get("value", "") for lang in ("it", "en")]
    kinds = {v["id"] for v in _current(data, "P31") if v}
    if not kinds.intersection(_VENUES) and not any(
        _PLACE_NAME.search(n) for n in names
    ):
        return None
    return names[0] or names[1] or data["id"]


def venue(data, fetch):
    """Follow at most two physical links, never ownership (P195) or region (P131)."""
    seen = {data["id"]}
    for depth in range(2):
        # Do not silently override contradictory coordinates with another address.
        if len(_current(data, "P625")) > 1:
            return None
        locations = _current(data, "P276")
        if depth and not locations:
            # A room may be part of a building, but a work may be part of a series.
            locations = _current(data, "P361")
        ids = {v.get("id") for v in locations if v}
        if len(ids) != 1 or None in locations:
            return None
        qid = ids.pop()
        if not qid or qid in seen or not re.fullmatch(r"Q[1-9][0-9]{0,15}", qid):
            return None
        seen.add(qid)
        data = fetch(qid)
        if data.get("id") != qid:
            return None
        name = _venue_name(data)
        if not name:
            return None
        point, _ = direct(data)
        if point:
            return point, {
                "url": f"https://www.wikidata.org/wiki/{qid}#P625",
                "title": f"Approximate location · {name}",
            }
    return None
