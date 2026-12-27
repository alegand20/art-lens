import json
import uuid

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
    client.post("/v1/recognize", params={"code": "bug"})
    failure, request = read_lines(capsys)
    assert (failure["event"], request["event"]) == ("request_failed", "request")
    assert "RuntimeError" in failure["traceback"]
    assert request["status"] == 503
    assert request["request_id"] == failure["request_id"]
