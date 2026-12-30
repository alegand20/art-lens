import logging
import time
from typing import Annotated

from fastapi import APIRouter, Depends, Request
from fastapi.responses import JSONResponse
from starlette.requests import ClientDisconnect

from ..auth import User, current_user
from ..cloud import CloudTimeout, CloudUnavailable, TokenRefused
from ..logs import log, request_id
from ..node import Node
from ..recognition.metadata import RecognitionMetadata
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
    # After a big photo the server no longer listens to the connection. This question makes it listen again, so
    # the same question, after the recognition, has the right answer.
    await request.is_disconnected()
    start = time.perf_counter()
    try:
        recognition = await node.recognizer.recognize(photo, metadata)
    except Busy:
        raise ApiError("busy", "Too many photos are waiting") from None
    except UnreadableImage:
        raise ApiError("invalid_request", "image: it cannot be read") from None
    edge_ms = _ms_since(start)
    if recognition.match is None:
        # The user may have given up in the meantime: a search on the cloud is slow and has a cost.
        if await request.is_disconnected():
            raise ClientDisconnect
        return await _ask_the_cloud(node, photo, metadata.suggesting(recognition.closest), user, edge_ms)
    return JSONResponse(
        {
            "request_id": metadata.request_id,
            "status": "recognized",
            "resolved_by": "edge",
            # The app already has the references from the nearby catalogue.
            "artwork": recognition.match.artwork.model_dump(mode="json") | {"references": []},
            "reason": None,
            "metrics": {"edge_ms": edge_ms, "cloud_ms": None},
        }
    )


async def _ask_the_cloud(
    node: Node, photo: bytes, metadata: RecognitionMetadata, user: User, edge_ms: float
) -> JSONResponse:
    """The answer of the cloud reaches the app as it is, with the time spent here."""
    start = time.perf_counter()
    try:
        status, answer = await node.cloud.recognize(photo, metadata, user.token)
    except TokenRefused:
        raise ApiError("unauthorized", "The cloud does not accept the token") from None
    except CloudTimeout:
        log("cloud_timeout", logging.WARNING, duration_ms=_ms_since(start))
        raise ApiError("cloud_timeout", "The cloud has the photo but has not answered in time") from None
    except CloudUnavailable as error:
        log("cloud_unavailable", logging.WARNING, reason=str(error), duration_ms=_ms_since(start))
        raise ApiError("cloud_unavailable", "Not recognized by the edge, and no answer from the cloud") from None
    log("cloud_answer", result=answer["status"], duration_ms=_ms_since(start))
    answer["metrics"] = (answer.get("metrics") or {}) | {"edge_ms": edge_ms}
    return JSONResponse(answer, status_code=status)


def _ms_since(start: float) -> float:
    return round((time.perf_counter() - start) * 1000, 1)
