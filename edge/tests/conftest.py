import logging
from typing import Annotated

import pytest
from fake_model import fake_models
from fastapi import Depends, FastAPI
from fastapi.testclient import TestClient
from mock_server import SAMPLE

from artlens_edge.api.app import create_app
from artlens_edge.api.errors import ApiError
from artlens_edge.auth import User, current_user
from artlens_edge.catalog.models import Artwork
from artlens_edge.config import load_settings
from artlens_edge.logs import JsonFormatter
from mock_cloud.state import MockCloud, Registration

ARENA = {"lat": 41.8902, "lon": 12.4922}


@pytest.fixture(autouse=True)
def logs_end_with_the_test():
    """`setup_logs` writes to the output of one test, which pytest closes at the end."""
    yield
    root = logging.getLogger()
    for handler in list(root.handlers):
        if isinstance(handler.formatter, JsonFormatter):
            root.removeHandler(handler)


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
    """The real app with fast models, plus two endpoints to try the token and the errors."""
    app = create_app(load_settings(env), fake_models())

    @app.get("/v1/user")
    async def user_id(user: Annotated[User, Depends(current_user)]) -> dict[str, str]:
        return {"user_id": user.user_id}

    @app.post("/v1/error")
    async def error(code: str) -> None:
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


@pytest.fixture
def cards() -> list[dict]:
    """The cards of Rome, as the cloud sends them."""
    cloud = MockCloud(SAMPLE)
    area = {"center": ARENA, "radius_m": 10000, "base_url": "https://a.example.org", "compute_level": 1}
    cloud.register("rome", Registration(**area))
    return cloud.sync("rome", None)["artworks"]


@pytest.fixture
def fill(app):
    """Put some cards in the node without a synchronization."""
    store, images = app.state.node.catalog, MockCloud(SAMPLE).images

    def apply(cards: list[dict], version: int = 1) -> None:
        artworks = [Artwork.model_validate(card) for card in cards]
        for artwork in artworks:
            for reference in artwork.references:
                store.image_path(reference.sha256).write_bytes(images[reference.image_id.split("--")[0]])
        store.activate(store.prepare(version, artworks))

    return apply
