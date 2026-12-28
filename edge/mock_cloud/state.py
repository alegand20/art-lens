"""What the mock cloud knows: artworks, images, nodes and simulated faults."""

import json
import math
from dataclasses import dataclass, field
from datetime import UTC, datetime
from hashlib import sha256
from pathlib import Path
from typing import Annotated, Any

from pydantic import BaseModel, Field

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
    delay_s: float = Field(default=0, ge=0)


@dataclass
class Node:
    registration: Registration
    version: int = 0
    cards: list[dict[str, Any]] = field(default_factory=list)
    applied_version: int | None = None
    last_seen: str | None = None


def distance_m(a: Point, b: Point) -> float:
    lat_a, lat_b = math.radians(a.lat), math.radians(b.lat)
    half = (
        math.sin((lat_b - lat_a) / 2) ** 2
        + math.cos(lat_a) * math.cos(lat_b) * math.sin(math.radians(b.lon - a.lon) / 2) ** 2
    )
    return 2 * 6_371_000 * math.asin(math.sqrt(half))


class MockCloud:
    def __init__(self, folder: Path) -> None:
        """Read `artworks.json`: cards like those of the contract, where every reference has a `file`."""
        self.artworks: dict[str, dict[str, Any]] = {}
        self.images: dict[str, bytes] = {}
        self.hidden: set[str] = set()
        self.nodes: dict[str, Node] = {}
        self.faults = Faults()
        # Images sent, in order: the tests check that nothing is downloaded twice.
        self.sent_images: list[str] = []

        for card in json.loads((folder / "artworks.json").read_text(encoding="utf-8")):
            self.artworks[card["artwork_id"]] = card
            for reference in card["references"]:
                self.images[reference["image_id"]] = (folder / reference.pop("file")).read_bytes()
                self._describe(reference)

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

    def sync(self, node_id: str, applied_version: int | None) -> dict[str, Any]:
        node = self.nodes[node_id]
        node.applied_version = applied_version
        node.last_seen = datetime.now(UTC).isoformat(timespec="seconds").replace("+00:00", "Z")

        cards = [
            json.loads(json.dumps(card | {"node_id": self._closest_node(card)}))
            for card in self.artworks.values()
            if card["artwork_id"] not in self.hidden and self._covers(node, card)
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

    def _covers(self, node: Node, card: dict[str, Any]) -> bool:
        area = node.registration
        return distance_m(area.center, Point(**card["location"])) <= area.radius_m

    def _closest_node(self, card: dict[str, Any]) -> str:
        place = Point(**card["location"])
        covering = [node_id for node_id, node in self.nodes.items() if self._covers(node, card)]
        return min(covering, key=lambda name: (distance_m(self.nodes[name].registration.center, place), name))
