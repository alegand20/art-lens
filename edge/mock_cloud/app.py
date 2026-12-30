"""HTTP interface: the part of the contract used with the edge, plus `/mock/...` to control the mock."""

import asyncio
import base64
import json
import time
from hashlib import sha256
from typing import Annotated, Any
from uuid import UUID

from fastapi import Depends, FastAPI, HTTPException, Query, Request, Response
from fastapi.responses import JSONResponse
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer
from pydantic import BaseModel, Field

from artlens_edge.api.errors import add_error_handlers
from artlens_edge.api.upload import read_recognition_request

from .state import Faults, HistoryEntry, MockCloud, Outcome, Point, ReceivedPhoto, Registration

# Any token is fine, but there must be one.
_any_token = Depends(HTTPBearer())
UserToken = Annotated[HTTPAuthorizationCredentials, _any_token]


def _user(credentials: UserToken) -> str:
    """The user written in a Firebase token, which changes every hour. Nothing is verified: this is a mock."""
    token = credentials.credentials
    try:
        body = token.split(".")[1]
        return str(json.loads(base64.urlsafe_b64decode(body + "=" * (-len(body) % 4)))["sub"])
    except (IndexError, KeyError, TypeError, ValueError):
        return token


User = Annotated[str, Depends(_user)]


class SyncRequest(BaseModel):
    applied_version: Annotated[int, Field(ge=0)] | None


class InterruptedResponse(Response):
    """Declare the whole image, send half of it and close the connection."""

    async def __call__(self, scope, receive, send) -> None:
        await send({"type": "http.response.start", "status": self.status_code, "headers": self.raw_headers})
        await send({"type": "http.response.body", "body": self.body[: len(self.body) // 2], "more_body": True})


def create_app(cloud: MockCloud) -> FastAPI:
    app = FastAPI(title="Art Lens mock cloud")
    add_error_handlers(app)

    async def simulate(status: int | None) -> None:
        await asyncio.sleep(cloud.faults.delay_s)
        if status is not None:
            raise HTTPException(status, "Simulated fault")

    @app.get("/v1/health")
    async def health() -> dict[str, str]:
        return {"status": "ok", "api_version": "v1"}

    @app.get("/v1/nodes", dependencies=[_any_token])
    async def list_nodes(
        lat: Annotated[float | None, Query(ge=-90, le=90)] = None,
        lon: Annotated[float | None, Query(ge=-180, le=180)] = None,
    ) -> dict[str, Any]:
        if (lat is None) != (lon is None):
            raise HTTPException(400, "lat and lon: send both or none")
        return {"nodes": cloud.list_nodes(None if lat is None else Point(lat=lat, lon=lon))}

    @app.put("/v1/nodes/{node_id}", status_code=204, dependencies=[_any_token])
    async def register_node(node_id: str, body: Registration) -> None:
        await simulate(cloud.faults.register_status)
        cloud.register(node_id, body)

    @app.post("/v1/nodes/{node_id}/sync", dependencies=[_any_token])
    async def sync_node(node_id: str, body: SyncRequest) -> dict[str, Any]:
        await simulate(cloud.faults.sync_status)
        if node_id not in cloud.nodes:
            raise HTTPException(404, "Unknown node")
        return cloud.sync(node_id, body.applied_version)

    @app.post("/v1/nodes/{node_id}/itineraries/sync", dependencies=[_any_token])
    async def sync_node_itineraries(node_id: str, body: SyncRequest) -> dict[str, Any]:
        await simulate(cloud.faults.itineraries_status)
        if node_id not in cloud.nodes:
            raise HTTPException(404, "Unknown node")
        return cloud.sync_itineraries(node_id, body.applied_version)

    @app.get("/v1/assets/{image_id}", dependencies=[_any_token])
    async def get_asset(image_id: str) -> Response:
        await simulate(cloud.faults.asset_status)
        if image_id not in cloud.images:
            raise HTTPException(404, "Unknown image")
        cloud.sent_images.append(image_id)
        data = cloud.images[image_id]
        if cloud.faults.corrupt_images:
            data = data[:-1] + bytes([data[-1] ^ 1])
        response = InterruptedResponse if cloud.faults.interrupted_images else Response
        return response(data, media_type="image/jpeg")

    @app.post("/v1/recognize")
    async def recognize(request: Request, user: UserToken) -> JSONResponse:
        photo, metadata = await read_recognition_request(request)
        body = metadata.model_dump(mode="json", exclude_unset=True)
        cloud.received.append(ReceivedPhoto(user.credentials, sha256(photo).hexdigest(), body))
        if cloud.faults.recognize_status is not None:
            raise HTTPException(cloud.faults.recognize_status, "Simulated fault")
        key = (user.credentials, metadata.request_id)
        if key not in cloud.recognitions:
            cloud.recognitions[key] = {
                "request_id": metadata.request_id, "status": "processing", "resolved_by": None, "artwork": None,
            }  # fmt: skip
            start = time.perf_counter()
            await asyncio.sleep(cloud.faults.recognize_delay_s)
            cloud_ms = round((time.perf_counter() - start) * 1000, 1)
            cloud.recognitions[key] = cloud.recognize(metadata.request_id, metadata.excluded_ids, cloud_ms)
        result = cloud.recognitions[key]
        return JSONResponse(result, status_code=202 if result["status"] == "processing" else 200)

    @app.get("/v1/recognitions/{request_id}")
    async def get_recognition(request_id: str, user: UserToken) -> dict[str, Any]:
        if (user.credentials, request_id) not in cloud.recognitions:
            raise HTTPException(404, "Unknown request")
        return cloud.recognitions[user.credentials, request_id]

    @app.get("/v1/history")
    async def list_history(
        user: User,
        limit: Annotated[int, Query(ge=1)] = 50,
        cursor: Annotated[str, Query(pattern=r"^[0-9]{1,9}\z")] = "0",
    ) -> dict[str, Any]:
        return cloud.list_history(user, int(cursor), limit)

    @app.put("/v1/history/{request_id}", status_code=204)
    async def put_history_entry(request_id: UUID, body: HistoryEntry, user: User) -> None:
        cloud.history.setdefault(user, {})[str(request_id)] = body

    @app.delete("/v1/history/{request_id}", status_code=204)
    async def delete_history_entry(request_id: UUID, user: User) -> None:
        cloud.history.get(user, {}).pop(str(request_id), None)

    @app.get("/mock/state")
    async def get_state() -> dict[str, Any]:
        return {
            "nodes": {
                node_id: node.registration.model_dump()
                | {
                    "catalog_version": node.version,
                    "applied_version": node.applied_version,
                    "last_seen": node.last_seen,
                    "artworks": len(node.cards),
                    "itineraries_version": node.itineraries_version,
                    "applied_itineraries_version": node.applied_itineraries_version,
                    "itineraries": [itinerary["title"] for itinerary in node.itineraries],
                }
                for node_id, node in cloud.nodes.items()
            },
            "artworks": {
                artwork_id: {"name": card["name"], "removed": artwork_id in cloud.hidden}
                for artwork_id, card in cloud.artworks.items()
            },
            "faults": cloud.faults.model_dump(),
            "recognition": cloud.outcome.model_dump() | {"photos_received": len(cloud.received)},
            "history_entries": sum(len(entries) for entries in cloud.history.values()),
        }

    def known(artwork_id: str) -> str:
        if artwork_id not in cloud.artworks:
            raise HTTPException(404, "Unknown artwork")
        return artwork_id

    @app.delete("/mock/artworks/{artwork_id}", status_code=204)
    async def remove_artwork(artwork_id: Annotated[str, Depends(known)]) -> None:
        cloud.hidden.add(artwork_id)

    @app.put("/mock/artworks/{artwork_id}", status_code=204)
    async def put_artwork_back(artwork_id: Annotated[str, Depends(known)]) -> None:
        cloud.hidden.discard(artwork_id)

    @app.put("/mock/recognition")
    async def set_outcome(outcome: Outcome) -> Outcome:
        """The answer for all the next photos."""
        if outcome.artwork_id is not None:
            known(outcome.artwork_id)
        elif outcome.status == "recognized":
            raise HTTPException(400, "artwork_id: missing")
        cloud.outcome = outcome
        return outcome

    @app.put("/mock/faults")
    async def set_faults(faults: Faults) -> Faults:
        """Replace all the faults: `{}` removes them."""
        cloud.faults = faults
        return faults

    return app
