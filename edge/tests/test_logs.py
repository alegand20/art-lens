import asyncio
import json
import time
import uuid

import httpx2
from fake_model import fake_models
from fastapi.testclient import TestClient
from mock_server import SAMPLE

from artlens_edge.api.app import create_app
from artlens_edge.config import load_settings
from artlens_edge.logs import setup_logs


def read_lines(capsys) -> list[dict]:
    return [json.loads(line) for line in capsys.readouterr().out.splitlines()]


# The logs are set up inside each test: a fixture would use an output that pytest closes before the test.


def test_one_line_for_every_request(client, capsys):
    setup_logs("rome", "INFO")
    client.get("/v1/health")
    client.get("/v1/nothing")
    first, second = read_lines(capsys)
    assert (first["method"], first["route"], first["status"]) == ("GET", "/v1/health", 200)
    assert (second["route"], second["status"]) == (None, 404)
    assert first["node_id"] == "rome"
    assert first["time"].endswith("Z")
    assert first["duration_ms"] >= 0
    assert uuid.UUID(first["request_id"]) != uuid.UUID(second["request_id"])


def test_no_token_and_no_position(client, auth, capsys):
    setup_logs("rome", "DEBUG")
    client.get("/v1/artworks", params={"lat": 41.123456, "lon": 12.654321}, headers=auth)
    client.get("/v1/artworks", params={"lat": 41.123456, "lon": 912.654321}, headers=auth)
    output = capsys.readouterr().out
    assert output.count('"event": "request"') == 2
    for private in ("test-alice", "41.123456", "12.654321"):
        assert private not in output


def test_failures_have_a_traceback_and_the_same_request_id(client, capsys):
    setup_logs("rome", "INFO")
    client.post("/v1/error", params={"code": "bug"})
    failure, request = read_lines(capsys)
    assert (failure["event"], request["event"]) == ("request_failed", "request")
    assert "RuntimeError" in failure["traceback"]
    assert request["status"] == 503
    assert request["request_id"] == failure["request_id"]


# --- Simulated delay


def test_without_a_delay_nothing_changes(client, capsys, monkeypatch):
    async def never(_):
        raise AssertionError("no wait expected")

    monkeypatch.setattr("artlens_edge.api.requests.asyncio.sleep", never)
    setup_logs("rome", "INFO")
    assert client.get("/v1/health").status_code == 200
    assert "simulated_delay_ms" not in read_lines(capsys)[0]


def test_the_delay_is_in_every_answer_and_in_the_log(env, auth, capsys):
    client = TestClient(create_app(load_settings(env | {"SIMULATED_DELAY_MS": "150"}), fake_models()))
    setup_logs("rome", "INFO")
    calls = [("/v1/health", auth, 200), ("/v1/artworks", {}, 401), ("/v1/artworks", auth, 400), ("/v1/no", auth, 404)]
    for path, headers, status in calls:
        start = time.perf_counter()
        assert client.get(path, headers=headers).status_code == status
        assert time.perf_counter() - start >= 0.15
    lines = [line for line in read_lines(capsys) if line["event"] == "request"]
    assert [line["status"] for line in lines] == [200, 401, 400, 404]
    assert all(line["simulated_delay_ms"] == 150 and line["duration_ms"] >= 150 for line in lines)


def test_the_delay_is_not_in_the_time_of_the_edge(env, auth, cards, fill):
    fill(cards)  # The second node finds this catalogue in the same folder.
    client = TestClient(create_app(load_settings(env | {"SIMULATED_DELAY_MS": "1000"}), fake_models()))
    data = {"request_id": str(uuid.uuid4()), "captured_at": "2026-12-28T10:00:00Z", "mode": "image_only"}
    photo = (SAMPLE / "temple-02.jpg").read_bytes()
    files = {"image": ("a.jpg", photo, "image/jpeg"), "metadata": (None, json.dumps(data), "application/json")}
    start = time.perf_counter()
    answer = client.post("/v1/recognize", files=files, headers=auth).json()
    assert time.perf_counter() - start >= 1
    assert (answer["status"], answer["resolved_by"]) == ("recognized", "edge")
    assert answer["metrics"]["edge_ms"] < 1000


def test_the_delays_do_not_add_up(env):
    app = create_app(load_settings(env | {"SIMULATED_DELAY_MS": "400"}), fake_models())

    async def many() -> list[int]:
        async with httpx2.AsyncClient(transport=httpx2.ASGITransport(app), base_url="http://edge") as client:
            answers = await asyncio.gather(*(client.get("/v1/health") for _ in range(10)))
            return [answer.status_code for answer in answers]

    start = time.perf_counter()
    assert asyncio.run(many()) == [200] * 10
    assert time.perf_counter() - start < 2  # One after the other they would need 4 seconds.
