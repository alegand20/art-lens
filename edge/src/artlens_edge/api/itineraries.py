"""The itineraries of the node, also without the cloud. The phone computes the tour."""

from typing import Annotated
from uuid import UUID

from fastapi import APIRouter, Depends, Query
from fastapi.responses import JSONResponse

from ..auth import current_user
from ..catalog.distance import distance_m
from ..catalog.models import Point
from ..itineraries.models import Itinerary
from ..node import Node
from .errors import ApiError
from .ready import ready_node

# Every endpoint of this file needs a user token.
router = APIRouter(dependencies=[Depends(current_user)])

# Limit of the contract.
_MAX_ITINERARIES = 50


@router.get("/v1/itineraries")
def list_itineraries(
    node: Annotated[Node, Depends(ready_node)],
    lat: Annotated[float | None, Query(ge=-90, le=90)] = None,
    lon: Annotated[float | None, Query(ge=-180, le=180)] = None,
) -> JSONResponse:
    """From the closest one, or by title without a position."""
    if (lat is None) != (lon is None):
        raise ApiError("invalid_request", "Send `lat` and `lon` together, or omit both")
    here = None if lat is None else Point(lat=lat, lon=lon)

    def order(itinerary: Itinerary) -> tuple[float | str, UUID]:
        first = distance_m(here, itinerary.center) if here else itinerary.title.casefold()
        # When the first value is the same the identifier decides, so that the order never changes.
        return first, itinerary.itinerary_id

    itineraries = sorted(node.itineraries.current.items, key=order)[:_MAX_ITINERARIES]
    return JSONResponse({"itineraries": [_summary(itinerary) for itinerary in itineraries]})


@router.get("/v1/itineraries/{itinerary_id}")
def get_itinerary(node: Annotated[Node, Depends(ready_node)], itinerary_id: UUID) -> JSONResponse:
    for itinerary in node.itineraries.current.items:
        if itinerary.itinerary_id == itinerary_id:
            return JSONResponse(itinerary.model_dump(mode="json"))
    raise ApiError("not_found", "Unknown itinerary")


def _summary(itinerary: Itinerary) -> dict:
    return itinerary.model_dump(mode="json", exclude={"stops"}) | {
        "stop_count": len(itinerary.stops),
        "artwork_count": sum(len(stop.artworks) for stop in itinerary.stops),
    }
