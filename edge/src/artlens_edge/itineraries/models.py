"""Itineraries received from the cloud. Unknown fields are kept and passed on to the app as they are."""

from typing import Annotated, Any
from uuid import UUID

from pydantic import BaseModel, Field, model_validator

from ..catalog.models import Card, Point, Received, Reference, Version

Title = Annotated[str, Field(min_length=1)]


class ItineraryArtwork(Card):
    """It has a position, but no reference images: the node may not recognize it yet."""

    references: list[Reference] = Field(max_length=0)


class Stop(Received):
    stop_id: str = Field(pattern=r"^[A-Za-z0-9:_-]+\z")
    name: Title
    location: Point
    artworks: list[ItineraryArtwork] = Field(min_length=1, max_length=5)


class Itinerary(Received):
    itinerary_id: UUID
    title: Title
    area_name: Title
    center: Point
    image: dict[str, Any] | None
    revision: int = Field(ge=1)
    stops: list[Stop] = Field(min_length=1, max_length=10)

    @model_validator(mode="after")
    def _identifiers_are_unique(self) -> "Itinerary":
        for name, values in {
            "stop_id": [stop.stop_id for stop in self.stops],
            "artwork_id": [artwork.artwork_id for stop in self.stops for artwork in stop.artworks],
        }.items():
            if len(values) != len(set(values)):
                raise ValueError(f"the same {name} appears more than once")
        return self


class ItinerarySyncAnswer(BaseModel):
    node_id: str
    itineraries_version: Version
    unchanged: bool
    itineraries: list[Itinerary]

    @property
    def version(self) -> int:
        return self.itineraries_version

    @model_validator(mode="after")
    def _identifiers_are_unique(self) -> "ItinerarySyncAnswer":
        if len(self.itineraries) != len({itinerary.itinerary_id for itinerary in self.itineraries}):
            raise ValueError("the same itinerary_id appears more than once")
        return self
