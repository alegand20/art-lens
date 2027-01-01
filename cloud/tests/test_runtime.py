import hashlib
import json
from unittest.mock import patch

import pytest
from fastapi.testclient import TestClient
from firebase_admin import auth
from test_api import POST, H, N, U, files

from lens import runtime
from lens.core import Memory


def test_production_no_mock(monkeypatch):
    for k in (
        "FIRESTORE_EMULATOR_HOST",
        "STORAGE_EMULATOR_HOST",
        "FIREBASE_AUTH_EMULATOR_HOST",
    ):
        monkeypatch.delenv(k, raising=False)
    monkeypatch.setenv(
        "NODE_HASHES", json.dumps({"rome": hashlib.sha256(b"random").hexdigest()})
    )
    monkeypatch.delenv("GEMINI_CALL_LIMIT", raising=False)
    monkeypatch.setattr(runtime, "backend", Memory)
    with (
        patch("firebase_admin.initialize_app"),
        patch.object(auth, "verify_id_token") as verify,
    ):
        client = TestClient(runtime.production())
        verify.side_effect = auth.InvalidIdTokenError("invalid")
        assert client.get(H, headers=U).status_code == 401
        verify.side_effect = None
        verify.return_value = {
            "uid": "a",
            "firebase": {"sign_in_provider": "anonymous"},
        }
        assert client.get(H, headers=U).status_code == 401
        verify.return_value = {"uid": "a", "firebase": {"sign_in_provider": "password"}}
        assert client.get(H, headers=U).status_code == 200
        assert client.post(POST, headers=U, files=files()).status_code == 503
        assert client.get("/v1/assets/asset", headers=N).status_code == 401
    monkeypatch.setenv("FIREBASE_AUTH_EMULATOR_HOST", "127.0.0.1:8089")
    with pytest.raises(RuntimeError):
        runtime.production()


def test_disallowed_url():
    from lens.sources import download

    with pytest.raises(ValueError):
        download("https://example.org/wikipedia/commons/thumb/file.jpg")


def test_metrics():
    from lens.metrics import summarize

    row = dict(
        configuration="cloud",
        sample="1",
        truth="wd:Q1",
        prediction="wd:Q1",
        status="recognized",
        tier="cloud",
        total_ms=20,
        mobile_edge_bytes=0,
        edge_cloud_bytes=0,
        direct_cloud_bytes=9,
        sync_bytes=0,
        gemini_calls=2,
    )
    result = summarize([row, dict(row, sample="2", truth="", total_ms=50)])
    assert result["cloud"]["accuracy"] == 0.5
    assert result["cloud"]["false_matches"] == 1 and result["cloud"]["p95_ms"] == 50
    with pytest.raises(ValueError):
        summarize([row, row])


def test_measurements_block_both_population_paths(monkeypatch):
    from lens import populate

    for key in (
        "FIRESTORE_EMULATOR_HOST",
        "STORAGE_EMULATOR_HOST",
        "FIREBASE_AUTH_EMULATOR_HOST",
    ):
        monkeypatch.delenv(key, raising=False)
    monkeypatch.setenv("NODE_HASHES", json.dumps({"rome": "a" * 64}))
    monkeypatch.setenv("GEMINI_CALL_LIMIT", "1000")
    monkeypatch.setenv("FREEZE_CATALOG", "true")
    monkeypatch.setenv("POPULATION_JOB", "should-not-run")
    with (
        patch("firebase_admin.initialize_app"),
        patch.object(runtime, "backend", return_value=Memory()) as backend,
        patch.object(runtime, "create") as create,
    ):
        runtime.production()
        engine = create.call_args.args[3]
        assert engine.max_calls == 1000 and engine.freeze_catalog
        assert create.call_args.kwargs["schedule"] is None
        monkeypatch.setattr("sys.argv", ["populate", "--cloud"])
        populate.main()
        backend.assert_called_once()


def test_measurements_limit_is_cumulative():
    from lens.core import Problem, reserve

    db = Memory()
    db.put("system/gemini", {"used": 72})
    for n in range(73, 1001):
        assert reserve(db, 1000) == n
    with pytest.raises(Problem) as exc:
        reserve(db, 1000)
    assert exc.value.status == 429 and db.get("system/gemini")["used"] == 1000
