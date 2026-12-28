from typing import Annotated

import pytest
from fastapi import Depends, FastAPI, Query
from fastapi.testclient import TestClient

from artlens_edge.api.app import create_app
from artlens_edge.api.errors import ApiError
from artlens_edge.auth import User, current_user
from artlens_edge.config import load_settings


@pytest.fixture
def env(tmp_path) -> dict[str, str]:
    return {
        "NODE_ID": "rome",
        "NODE_LAT": "41.8902",
        "NODE_LON": "12.4922",
        "NODE_RADIUS_M": "10000",
        "NODE_BASE_URL": "https://edge-rome.example.org",
        "NODE_TOKEN": "node-secret",
        "CLOUD_URL": "https://cloud.example.org",
        "AUTH_MODE": "test",
        "DATA_DIR": str(tmp_path / "data"),
    }


@pytest.fixture
def app(env) -> FastAPI:
    """The real app, plus stand-ins for the endpoints of the next phases."""
    app = create_app(load_settings(env))

    @app.get("/v1/artworks")
    async def artworks(
        lat: Annotated[float, Query(ge=-90, le=90)],
        lon: Annotated[float, Query(ge=-180, le=180)],
        user: Annotated[User, Depends(current_user)],
    ) -> dict[str, str]:
        return {"user_id": user.user_id}

    @app.get("/v1/references/{image_id}/thumbnail")
    async def thumbnail(image_id: str) -> None:
        raise ApiError("not_found", "Unknown image")

    @app.post("/v1/recognize")
    async def recognize(code: str) -> None:
        if code == "bug":
            raise RuntimeError("internal detail")
        raise ApiError(code, "Example")

    return app


@pytest.fixture
def client(app) -> TestClient:
    return TestClient(app)


@pytest.fixture
def auth() -> dict[str, str]:
    return {"Authorization": "Bearer test-alice"}
