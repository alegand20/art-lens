"""What the phone reads from the catalogue of the node."""

from base64 import b64encode
from typing import Annotated, Any

from fastapi import APIRouter, Depends, Query, Request, Response
from fastapi.responses import JSONResponse

from ..auth import current_user
from ..catalog.distance import distance_m
from ..catalog.models import Artwork, Point
from ..catalog.store import Catalog
from ..node import Node
from ..vision.images import thumbnail
from .errors import ApiError
from .ready import ready_node

# Every endpoint of this file needs a user token.
router = APIRouter(dependencies=[Depends(current_user)])

# Limit of the contract. The first ones are taken, in the order of the cloud.
_MAX_REFERENCES = 4


@router.get("/v1/artworks")
def list_nearby_artworks(
    request: Request,
    node: Annotated[Node, Depends(ready_node)],
    lat: Annotated[float, Query(ge=-90, le=90)],
    lon: Annotated[float, Query(ge=-180, le=180)],
    radius_m: Annotated[float, Query(gt=0, allow_inf_nan=False)] = 300,
    limit: Annotated[int, Query(ge=1)] = 50,
) -> JSONResponse:
    store = node.catalog
    catalog = store.current
    here = Point(lat=lat, lon=lon)
    distances = [(distance_m(here, artwork.location), artwork.artwork_id, artwork) for artwork in catalog.artworks]
    # At the same distance the identifier decides, so that the order never changes between two requests.
    nearby = sorted((item for item in distances if item[0] <= radius_m), key=lambda item: item[:2])
    return JSONResponse(
        {
            "node_id": request.app.state.settings.node_id,
            # Before the first synchronization the node has nothing: the version of an empty node is 0.
            "catalog_version": catalog.version or 0,
            "embedding_version": store.models.phone.version,
            "total_in_radius": len(nearby),
            "artworks": [_card(artwork, catalog) for _, _, artwork in nearby[:limit]],
        }
    )


@router.get("/v1/references/{image_id}/thumbnail")
def get_reference_thumbnail(node: Annotated[Node, Depends(ready_node)], image_id: str) -> Response:
    store = node.catalog
    for reference in store.current.references():
        if reference.image_id == image_id:
            try:
                image = store.image_path(reference.sha256).read_bytes()
            except FileNotFoundError:
                break  # Removed by a new version just now.
            return Response(thumbnail(image), media_type="image/jpeg")
    raise ApiError("not_found", "Unknown image")


def _card(artwork: Artwork, catalog: Catalog) -> dict[str, Any]:
    """The card of the cloud, with embeddings and previews in place of the original images."""
    card = artwork.model_dump(mode="json")
    card["references"] = [
        reference.model_dump(mode="json", exclude={"asset_path"})
        | {
            "embedding_b64": b64encode(catalog.phone_embeddings[reference.sha256]).decode(),
            "thumbnail_path": f"/v1/references/{reference.image_id}/thumbnail",
        }
        for reference in artwork.references[:_MAX_REFERENCES]
    ]
    return card
