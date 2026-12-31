"""What the mock cloud knows: artworks, images, itineraries, nodes, history of the users and simulated faults."""

import json
import math
from collections.abc import Iterable
from dataclasses import dataclass, field
from datetime import UTC, datetime
from hashlib import sha256
from pathlib import Path
from typing import Annotated, Any, Literal

from pydantic import AwareDatetime, BaseModel, Field

from artlens_edge.catalog.models import Artwork, Reference

Status = Annotated[int, Field(ge=400, le=599)]


class Point(BaseModel):
    lat: float = Field(ge=-90, le=90)
    lon: float = Field(ge=-180, le=180)


class Registration(BaseModel):
    center: Point
    radius_m: float = Field(gt=0)
    base_url: str
    compute_level: int = Field(ge=1)


class Faults(BaseModel, extra="forbid"):
    """Problems to simulate. The default values mean that everything works."""

    register_status: Status | None = None
    sync_status: Status | None = None
    asset_status: Status | None = None
    corrupt_images: bool = False
    interrupted_images: bool = False
    # With 404 the mock answers like a cloud that does not know the itineraries yet.
    itineraries_status: Status | None = None
    invalid_itinerary: bool = False
    delay_s: float = Field(default=0, ge=0)
    recognize_status: Status | None = None
    recognize_delay_s: float = Field(default=0, ge=0)


class Outcome(BaseModel, extra="forbid"):
    """What the mock says about every photo: it does not look at them."""

    status: Literal["recognized", "uncertain", "unknown"] = "unknown"
    artwork_id: str | None = None


class HistoryArtwork(Artwork):
    node_id: str | None
    references: list[Reference] = Field(max_length=0)


class HistoryEntry(BaseModel, extra="forbid"):
    recognized_at: AwareDatetime
    mode: Literal["on_site", "image_only"]
    status: Literal["recognized", "uncertain"]
    resolved_by: Literal["mobile", "edge", "cloud"]
    artwork: HistoryArtwork


@dataclass(frozen=True)
class ReceivedPhoto:
    """A request of recognition, to check what the edge sends."""

    token: str
    photo_sha256: str
    metadata: dict[str, Any]


@dataclass
class Node:
    registration: Registration
    version: int = 0
    cards: list[dict[str, Any]] = field(default_factory=list)
    applied_version: int | None = None
    last_seen: str | None = None
    itineraries_version: int = 0
    itineraries: list[dict[str, Any]] = field(default_factory=list)
    applied_itineraries_version: int | None = None


def distance_m(a: Point, b: Point) -> float:
    lat_a, lat_b = math.radians(a.lat), math.radians(b.lat)
    half = (
        math.sin((lat_b - lat_a) / 2) ** 2
        + math.cos(lat_a) * math.cos(lat_b) * math.sin(math.radians(b.lon - a.lon) / 2) ** 2
    )
    return 2 * 6_371_000 * math.asin(math.sqrt(half))


class MockCloud:
    def __init__(self, folder: Path) -> None:
        """Read `artworks.json`: cards like those of the contract, where every reference has a `file`.

        `itineraries.json` is optional. Its stops contain only the identifiers of the artworks.
        """
        self.artworks: dict[str, dict[str, Any]] = {}
        self.images: dict[str, bytes] = {}
        self.hidden: set[str] = set()
        self.nodes: dict[str, Node] = {}
        self.faults = Faults()
        # Images sent, in order: the tests check that nothing is downloaded twice.
        self.sent_images: list[str] = []
        self.outcome = Outcome()
        self.received: list[ReceivedPhoto] = []
        # Results by token and request: the same request is never searched twice.
        self.recognitions: dict[tuple[str, str], dict[str, Any]] = {}
        # Entries by user and request.
        self.history: dict[str, dict[str, HistoryEntry]] = {}

        for card in json.loads((folder / "artworks.json").read_text(encoding="utf-8")):
            self.artworks[card["artwork_id"]] = card
            for reference in card["references"]:
                self.images[reference["image_id"]] = (folder / reference.pop("file")).read_bytes()
                self._describe(reference)
        self.itineraries: list[dict[str, Any]] = []
        if (folder / "itineraries.json").is_file():
            self.itineraries = json.loads((folder / "itineraries.json").read_text(encoding="utf-8"))

    def _describe(self, reference: dict[str, Any]) -> None:
        image_id = reference["image_id"]
        reference["sha256"] = sha256(self.images[image_id]).hexdigest()
        reference["asset_path"] = f"/v1/assets/{image_id}"

    def replace_image(self, image_id: str, data: bytes) -> None:
        self.images[image_id] = data
        for card in self.artworks.values():
            for reference in card["references"]:
                if reference["image_id"] == image_id:
                    reference["revision"] += 1
                    self._describe(reference)

    def register(self, node_id: str, registration: Registration) -> None:
        """Repeating the call only replaces the data of the node."""
        if node_id in self.nodes:
            self.nodes[node_id].registration = registration
        else:
            self.nodes[node_id] = Node(registration)

    def list_nodes(self, place: Point | None) -> list[dict[str, Any]]:
        """In the order of the contract: first the nodes that cover the place, by power and distance, then the others."""

        def preference(item: tuple[str, Node]) -> tuple[bool, int, float]:
            area = item[1].registration
            distance = distance_m(area.center, place)
            covers = distance <= area.radius_m
            return not covers, -area.compute_level if covers else 0, distance

        nodes = list(self.nodes.items()) if place is None else sorted(self.nodes.items(), key=preference)
        return [
            {"node_id": node_id, "last_seen": node.last_seen, "enabled": True}
            | node.registration.model_dump(exclude={"compute_level"})
            for node_id, node in nodes
        ]

    def sync(self, node_id: str, applied_version: int | None) -> dict[str, Any]:
        node = self.nodes[node_id]
        node.applied_version = applied_version
        node.last_seen = datetime.now(UTC).isoformat(timespec="seconds").replace("+00:00", "Z")

        cards = [
            json.loads(json.dumps(card | {"node_id": self._closest_node(card["location"])}))
            for card in self.artworks.values()
            # Without a position or without images an artwork can only be in an itinerary.
            if card["artwork_id"] not in self.hidden and card["references"] and self._covers(node, card["location"])
        ]
        # The version grows only when something has changed for this node. A new empty node stays at 0.
        if cards != node.cards:
            node.cards = cards
            node.version += 1

        unchanged = node.version == applied_version
        return {
            "node_id": node_id,
            "catalog_version": node.version,
            "unchanged": unchanged,
            "artworks": [] if unchanged else node.cards,
        }

    def sync_itineraries(self, node_id: str, applied_version: int | None) -> dict[str, Any]:
        node = self.nodes[node_id]
        node.applied_itineraries_version = applied_version
        itineraries = [
            itinerary
            for itinerary in map(self._itinerary, self.itineraries)
            if itinerary and all(self._covers(node, stop["location"]) for stop in itinerary["stops"])
        ]
        # The cards are inside, so a new description also makes a new version.
        if itineraries != node.itineraries:
            node.itineraries = itineraries
            node.itineraries_version += 1

        if self.faults.invalid_itinerary:
            return {
                "node_id": node_id,
                "itineraries_version": node.itineraries_version + 1,
                "unchanged": False,
                "itineraries": [*itineraries, {"title": "Itinerary without stops"}],
            }
        unchanged = node.itineraries_version == applied_version
        return {
            "node_id": node_id,
            "itineraries_version": node.itineraries_version,
            "unchanged": unchanged,
            "itineraries": [] if unchanged else itineraries,
        }

    def _itinerary(self, plan: dict[str, Any]) -> dict[str, Any] | None:
        """With the cards as they are now. A stop without artworks disappears, and so does an itinerary without stops."""
        stops = []
        for stop in plan["stops"]:
            cards = []
            for card in (self.artworks[artwork_id] for artwork_id in stop["artworks"] if artwork_id not in self.hidden):
                place = card["location"] or stop["location"]
                cards.append(card | {"location": place, "node_id": self._closest_node(place), "references": []})
            if cards:
                stops.append(stop | {"artworks": cards})
        if not stops:
            return None
        center = {name: round(sum(stop["location"][name] for stop in stops) / len(stops), 6) for name in ("lat", "lon")}
        itinerary = plan | {"center": center, "image": stops[0]["artworks"][0]["image"], "stops": stops}
        # A copy: what happens later to the cards must not change what a node has already received.
        return json.loads(json.dumps(itinerary))

    def recognize(self, request_id: str, excluded_ids: Iterable[str], cloud_ms: float) -> dict[str, Any]:
        """The chosen outcome. A recognized artwork enters the catalogue, so the edges receive it."""
        status, artwork_id = self.outcome.status, self.outcome.artwork_id
        if artwork_id in excluded_ids:
            status, artwork_id = "unknown", None
        if status == "recognized":
            self.hidden.discard(artwork_id)
        artwork = None
        if status != "unknown" and artwork_id is not None:
            artwork = self.artworks[artwork_id]
            artwork = artwork | {"node_id": self._closest_node(artwork["location"]), "references": []}
        return {
            "request_id": request_id,
            "status": status,
            "resolved_by": "cloud",
            "artwork": artwork,
            "reason": "mock",
            "metrics": {"edge_ms": None, "cloud_ms": cloud_ms},
        }

    def list_history(self, user: str, start: int, limit: int) -> dict[str, Any]:
        """One page, most recent first. The cursor is the number of entries already sent."""
        entries = sorted(self.history.get(user, {}).items(), key=lambda item: item[1].recognized_at, reverse=True)
        end = start + limit
        return {
            "items": [{"request_id": name} | entry.model_dump(mode="json") for name, entry in entries[start:end]],
            "next_cursor": str(end) if end < len(entries) else None,
        }

    def _covers(self, node: Node, place: dict[str, float] | None) -> bool:
        area = node.registration
        return place is not None and distance_m(area.center, Point(**place)) <= area.radius_m

    def _closest_node(self, place: dict[str, float] | None) -> str | None:
        covering = [node_id for node_id, node in self.nodes.items() if self._covers(node, place)]
        return min(
            covering,
            key=lambda name: (distance_m(self.nodes[name].registration.center, Point(**place)), name),
            default=None,
        )
