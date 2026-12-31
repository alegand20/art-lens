"""The start of the node: what it answers while the models are loading, and how it stops if it cannot work."""

import os
import shutil
import subprocess
import sys
import threading
from pathlib import Path

import pytest
from contract import check_error, check_response
from fake_model import fake_models
from fastapi.testclient import TestClient
from mock_server import MockServer, wait_until

from artlens_edge.api.app import create_app
from artlens_edge.config import ConfigError, load_settings
from artlens_edge.vision.phone import MODEL_FILE

MODELS = Path(os.environ.get("MODELS_DIR") or "/models")


def test_while_the_models_are_loading(env, auth, monkeypatch):
    loaded = threading.Event()

    def slow_models(_):
        assert loaded.wait(10)
        return fake_models(compute_level=2)

    monkeypatch.setattr("artlens_edge.api.app.load_models", slow_models)
    cloud = MockServer()
    try:
        app = create_app(load_settings(env | {"CLOUD_URL": cloud.url, "SYNC_INTERVAL_S": "0.05"}))
        with TestClient(app) as client:
            position = {"lat": 41.89, "lon": 12.49}
            get = [("get", path) for path in ("/v1/health", "/v1/artworks", "/v1/itineraries")]
            for method, path in (*get, ("post", "/v1/recognize")):
                response = client.request(method, path, params=position, headers=auth)
                check_error(response, 503, "unavailable")
                check_response(method, path, response)
            check_error(client.get("/v1/references/any/thumbnail", headers=auth), 503, "unavailable")
            check_error(client.get("/v1/artworks", params=position), 401, "unauthorized")
            assert not cloud.cloud.nodes  # The cloud must not send phones to a node that is not ready.
            loaded.set()
            wait_until(lambda: client.get("/v1/health").status_code == 200)
            wait_until(lambda: app.state.node.catalog.current.version == 1)
        # The result of the hardware check reaches the cloud.
        assert cloud.cloud.nodes["rome"].registration.compute_level == 2
    finally:
        loaded.set()
        cloud.stop()


@pytest.mark.parametrize("error", [ConfigError("MODELS_DIR: missing"), RuntimeError("anything")])
def test_a_failed_start_is_reported(env, monkeypatch, error):
    def broken(_):
        raise error

    monkeypatch.setattr("artlens_edge.api.app.load_models", broken)
    failures = []
    with TestClient(create_app(load_settings(env), on_failure=failures.append)) as client:
        wait_until(lambda: failures)
        check_error(client.get("/v1/health"), 503, "unavailable")
    assert failures == [error]


@pytest.mark.skipif(not (MODELS / MODEL_FILE).is_file(), reason=f"{MODEL_FILE} is not in models/")
def test_the_process_stops_when_the_weights_are_missing(env, tmp_path):
    shutil.copy(MODELS / MODEL_FILE, tmp_path)
    result = subprocess.run(
        [sys.executable, "-m", "artlens_edge"],
        env=os.environ | env | {"MODELS_DIR": str(tmp_path)}, capture_output=True, text=True, timeout=60,
    )  # fmt: skip
    assert (result.returncode, "Traceback" in result.stderr) == (2, False)
    assert "MODELS_DIR: megaloc.safetensors is missing" in result.stderr
