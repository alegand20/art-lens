import time
from typing import Annotated

from fastapi import APIRouter, Depends, Request
from fastapi.responses import JSONResponse

from ..auth import User, current_user
from ..logs import request_id
from ..node import Node
from ..recognition.recognizer import Busy
from ..vision.images import UnreadableImage
from .errors import ApiError
from .ready import ready_node
from .upload import read_recognition_request

router = APIRouter()


@router.post("/v1/recognize")
async def recognize(
    request: Request,
    # In this order: nothing is said to who has no valid token.
    user: Annotated[User, Depends(current_user)],
    node: Annotated[Node, Depends(ready_node)],
) -> JSONResponse:
    photo, metadata = await read_recognition_request(request)
    # The same identifier follows the photo on the phone, here and on the cloud.
    request_id.set(metadata.request_id)
    start = time.perf_counter()
    try:
        match = await node.recognizer.recognize(photo, metadata)
    except Busy:
        raise ApiError("busy", "Too many photos are waiting") from None
    except UnreadableImage:
        raise ApiError("invalid_request", "image: it cannot be read") from None
    if match is None:
        raise ApiError("cloud_unavailable", "Not recognized by the edge, and the cloud is not connected yet")
    return JSONResponse(
        {
            "request_id": metadata.request_id,
            "status": "recognized",
            "resolved_by": "edge",
            # The app already has the references from the nearby catalogue.
            "artwork": match.artwork.model_dump(mode="json") | {"references": []},
            "reason": None,
            "metrics": {"edge_ms": round((time.perf_counter() - start) * 1000, 1), "cloud_ms": None},
        }
    )
