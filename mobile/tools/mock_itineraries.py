"""INVENTED itineraries for tools/mock_edge.py and tools/mock_cloud.py, as in the API contract 1.4.0.

Nobody prepared these visits. The cards of the artworks are the ones of tools/mock_catalog.json, which the phone can really
recognize. The first itinerary is the example of the contract: its museum and its paintings do not exist.
"""

import json
import math
from pathlib import Path

HERE = Path(__file__).resolve().parent
CARDS = {a["artwork_id"]: {**a, "references": []} for a in json.loads((HERE / "mock_catalog.json").read_text("utf-8"))["artworks"]}
EXAMPLE = json.loads((HERE.parents[1] / "contracts/fixtures/itinerary.json").read_text("utf-8"))
EARTH_RADIUS_M = 6_371_000

# What a server can do with the itineraries, as an option of both mocks.
CASES = {
    "all": "the three itineraries",
    "none": "an empty list",
    "old": "404, as a server of version 1.3.1",
    "list-only": "the list, but 404 to every detail",
    "unavailable": "503",
}


def distance_m(lat: float, lon: float, point: dict) -> float:
    a, b = math.radians(lat), math.radians(point["lat"])
    half = math.sin((b - a) / 2) ** 2 + math.cos(a) * math.cos(b) * math.sin(math.radians(point["lon"] - lon) / 2) ** 2
    return 2 * EARTH_RADIUS_M * math.asin(math.sqrt(half))


def invented_itinerary(number: int, title: str, *stops: str | tuple[str, ...]) -> dict:
    """A stop is an artwork, or more of them in the place of the first one."""
    groups = [[CARDS[key] for key in ([stop] if isinstance(stop, str) else stop)] for stop in stops]
    places = [cards[0]["location"] for cards in groups]
    return {
        "itinerary_id": f"00000000-0000-4000-9000-{number:012d}",
        "title": title,
        "area_name": "Roma",
        "center": {axis: round(sum(place[axis] for place in places) / len(places), 6) for axis in ("lat", "lon")},
        "image": groups[0][0]["image"],
        "revision": 1,
        "stops": [
            {"stop_id": cards[0]["artwork_id"], "name": cards[0]["name"], "location": cards[0]["location"], "artworks": cards}
            for cards in groups
        ],
    }


ITINERARIES = [
    EXAMPLE,
    invented_itinerary(1, "Roma antica di prova", "wd:Q10285", "wd:Q5786", "wd:Q192784", "wd:Q99309", "wd:Q725404"),
    # As many stops as the contract allows. The Moses is inside the church of the first one.
    invented_itinerary(
        2, "Dieci tappe di prova", ("wd:Q542070", "wd:Q1989744"), "wd:Q186282", "wd:Q733890", "wd:Q569253", "wd:Q1568136",
        "wd:Q1333433", "wd:Q1136614", "wd:Q185382", "wd:Q655470", "wd:Q486382",
    ),
]


def summary(itinerary: dict) -> dict:
    counts = {"stop_count": len(itinerary["stops"]), "artwork_count": sum(len(s["artworks"]) for s in itinerary["stops"])}
    return {key: value for key, value in itinerary.items() if key != "stops"} | counts


def answer_itineraries(path: str, query: dict[str, list[str]], case: str) -> dict | int:
    """The body of the answer to `/v1/itineraries` or `/v1/itineraries/{itinerary_id}`, or the status of an error."""
    if case in ("old", "unavailable"):
        return {"old": 404, "unavailable": 503}[case]
    known = [] if case == "none" else ITINERARIES
    if path != "/v1/itineraries":
        found = next((i for i in known if path == f"/v1/itineraries/{i['itinerary_id']}"), None)
        return 404 if found is None or case == "list-only" else found
    try:
        position = [float(query[name][0]) for name in ("lat", "lon") if name in query]
    except ValueError:
        return 400
    if len(position) == 1 or position and not (-90 <= position[0] <= 90 and -180 <= position[1] <= 180):
        return 400
    order = (lambda i: distance_m(*position, i["center"])) if position else (lambda i: i["title"].casefold())
    return {"itineraries": [summary(i) for i in sorted(known, key=order)]}
