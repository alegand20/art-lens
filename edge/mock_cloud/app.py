"""HTTP interface: the part of the contract used by the edge, plus `/mock/...` to control the mock."""

import asyncio
from typing import Annotated, Any

from fastapi import Depends, FastAPI, HTTPException, Response
from fastapi.security import HTTPBearer
from pydantic import BaseModel, Field

from artlens_edge.api.errors import add_error_handlers

from .state import Faults, MockCloud, Registration

# Any token is fine, but the node must send one.
_node_token = Depends(HTTPBearer())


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

    @app.put("/v1/nodes/{node_id}", status_code=204, dependencies=[_node_token])
    async def register_node(node_id: str, body: Registration) -> None:
        await simulate(cloud.faults.register_status)
        cloud.register(node_id, body)

    @app.post("/v1/nodes/{node_id}/sync", dependencies=[_node_token])
    async def sync_node(node_id: str, body: SyncRequest) -> dict[str, Any]:
        await simulate(cloud.faults.sync_status)
        if node_id not in cloud.nodes:
            raise HTTPException(404, "Unknown node")
        return cloud.sync(node_id, body.applied_version)

    @app.get("/v1/assets/{image_id}", dependencies=[_node_token])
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
                }
                for node_id, node in cloud.nodes.items()
            },
            "artworks": {
                artwork_id: {"name": card["name"], "removed": artwork_id in cloud.hidden}
                for artwork_id, card in cloud.artworks.items()
            },
            "faults": cloud.faults.model_dump(),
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

    @app.put("/mock/faults")
    async def set_faults(faults: Faults) -> Faults:
        """Replace all the faults: `{}` removes them."""
        cloud.faults = faults
        return faults

    return app
