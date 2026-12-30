"""The photos that the edge does not recognize go to the cloud: here to the mock, on a real port."""

import json
import socket
import threading
import time
from concurrent.futures import ThreadPoolExecutor
from hashlib import sha256

import httpx2
import pytest
from contract import check_error, check_response
from fake_model import fake_models
from fastapi import FastAPI, Request, Response
from mock_server import MockServer, Server, wait_until
from test_recognize import ARENA, FOUNTAIN, PATH, PHOTO, REQUEST_ID, TEMPLE, Gate, form, metadata

from artlens_edge.api.app import create_app
from artlens_edge.config import load_settings
from artlens_edge.logs import setup_logs
from mock_cloud.state import Faults, Outcome


@pytest.fixture
def mock():
    server = MockServer()
    yield server
    server.stop()


@pytest.fixture
def start(env, mock):
    """Start an edge, connected to the mock unless the test says otherwise."""
    servers = []

    def run(**changes: str) -> Server:
        app = create_app(load_settings(env | {"CLOUD_URL": mock.url} | changes), fake_models())
        servers.append(Server(app))
        return servers[-1]

    yield run
    for server in servers:
        server.stop()


@pytest.fixture
def send(auth):
    def post(edge: Server, data: dict | None = None, photo: bytes = PHOTO) -> httpx2.Response:
        response = httpx2.post(edge.url + PATH, files=form(photo, data), headers=auth, timeout=20)
        check_response("post", PATH, response)
        return response

    return post


def full(edge: Server) -> None:
    """Wait for the catalogue of Rome."""
    wait_until(lambda: len(edge._app.state.node.catalog.current.artworks) == 3)


# --- The answer


@pytest.mark.parametrize(
    ("status", "artwork_id"), [("recognized", FOUNTAIN), ("uncertain", FOUNTAIN), ("uncertain", None), ("unknown", None)]
)
def test_the_answer_of_the_cloud_reaches_the_app(mock, start, send, auth, status, artwork_id):
    mock.cloud.outcome = Outcome(status=status, artwork_id=artwork_id)
    response = send(start())
    assert response.status_code == 200
    answer = response.json()
    assert (answer["status"], answer["resolved_by"], answer["request_id"]) == (status, "cloud", REQUEST_ID)
    assert (answer["artwork"] or {}).get("artwork_id") == artwork_id

    # Only the time spent on the edge is different from what the cloud has said.
    original = httpx2.get(f"{mock.url}/v1/recognitions/{REQUEST_ID}", headers=auth).json()
    assert original["metrics"]["edge_ms"] is None
    assert answer["metrics"].pop("edge_ms") > 0
    original["metrics"].pop("edge_ms")
    assert answer == original


def test_an_answer_still_in_progress(mock, start, send):
    """The app has sent the same photo twice: the second time the cloud says that it is working on it."""
    mock.cloud.faults = Faults(recognize_delay_s=1)
    edge = start()
    with ThreadPoolExecutor(1) as pool:
        first = pool.submit(send, edge)
        wait_until(lambda: mock.cloud.recognitions)
        second = send(edge)
        assert (second.status_code, second.json()["status"]) == (202, "processing")
        assert first.result().json()["status"] == "unknown"
    assert send(edge).json()["status"] == "unknown"


# --- What the cloud receives


def test_the_cloud_receives_the_same_request(mock, start, send):
    edge = start()
    full(edge)
    data = metadata(
        mode="on_site", location={"lat": 41.8902, "lon": 12.4922, "accuracy_m": 12.5}, heading_deg=90,
        excluded_ids=[TEMPLE], ocr_text="Perché «no»?\r\n--x", new_field={"from": "a newer app"},
    )  # fmt: skip
    photo = PHOTO + b"\r\n--\r\n\x00after the end"
    send(edge, data, photo)
    [received] = mock.cloud.received
    assert received.token == "test-alice"  # Of the user, not of the node.
    assert received.photo_sha256 == sha256(photo).hexdigest()
    # The artworks near the photo, never the excluded one.
    suggested = received.metadata.pop("candidate_ids")
    assert ARENA in suggested and TEMPLE not in suggested
    assert received.metadata == data


def test_the_suggestions_of_the_edge_come_first(mock, start, send):
    edge = start()
    full(edge)
    send(edge, metadata(candidate_ids=["wd:Q10285", ARENA]))
    suggested = mock.cloud.received[0].metadata["candidate_ids"]
    assert sorted(suggested[:3]) == [ARENA, FOUNTAIN, TEMPLE]
    assert suggested[3:] == ["wd:Q10285"]


def test_the_cloud_receives_nothing_when_the_edge_recognizes(mock, start, send):
    edge = start()
    full(edge)
    photo = mock.cloud.images["arena-01"]
    assert send(edge, photo=photo).json()["resolved_by"] == "edge"
    assert mock.cloud.received == []
    # The same photo, but the user has said that it is not that artwork.
    assert send(edge, metadata(excluded_ids=[ARENA]), photo).json()["resolved_by"] == "cloud"


@pytest.mark.parametrize("extra_bytes", [0, 3_000_000])
@pytest.mark.parametrize("leaves", [True, False])
def test_a_phone_that_leaves_costs_nothing(capsys, mock, start, auth, leaves, extra_bytes):
    # `capsys` is the first fixture, so the output is still open when the servers stop.
    setup_logs("rome", "INFO")
    edge = start()
    recognizer = edge._app.state.node.recognizer
    gate = recognizer._model = Gate()
    body = httpx2.Request("POST", edge.url + PATH, files=form(PHOTO + bytes(extra_bytes)), headers=auth)
    lines = [f"{name}: {value}" for name, value in body.headers.items()]
    with socket.create_connection(("127.0.0.1", edge.port)) as phone:
        phone.sendall("\r\n".join([f"POST {PATH} HTTP/1.1", *lines, "", ""]).encode() + body.read())
        wait_until(lambda: gate.running == 1)
        if leaves:
            phone.close()
            time.sleep(0.2)
        gate.open.set()
        output = []

        def finished() -> bool:
            output.extend(json.loads(line) for line in capsys.readouterr().out.splitlines())
            return any(line.get("route") == PATH for line in output)

        wait_until(finished)
    events = [line["event"] for line in output]
    assert len(mock.cloud.received) == (0 if leaves else 1)
    assert ("client_disconnected" in events, "cloud_answer" in events) == (leaves, not leaves)
    assert "request_failed" not in events


# --- Problems


def test_the_cloud_is_off(mock, start, send):
    edge = start()
    mock.stop()
    start_time = time.monotonic()
    check_error(send(edge), 503, "cloud_unavailable")
    assert time.monotonic() - start_time < 5
    # It is used again as soon as it is back.
    mock.start()
    assert send(edge).json()["resolved_by"] == "cloud"


def test_the_cloud_is_slow(mock, start, send, auth):
    mock.cloud.outcome = Outcome(status="recognized", artwork_id=FOUNTAIN)
    mock.cloud.faults = Faults(recognize_delay_s=1.5)
    edge = start(CLOUD_TIMEOUT_S="0.7")
    check_error(send(edge), 503, "cloud_timeout")

    # The app does not send the photo again: it asks the cloud.
    def outcome() -> str:
        response = httpx2.get(f"{mock.url}/v1/recognitions/{REQUEST_ID}", headers=auth)
        check_response("get", "/v1/recognitions/{request_id}", response)
        return response.json()["status"]

    assert outcome() == "processing"
    wait_until(lambda: outcome() == "recognized")
    assert len(mock.cloud.received) == 1


@pytest.mark.parametrize("status", [400, 403, 404, 429, 500, 503])
def test_an_error_of_the_cloud_is_not_an_error_of_the_node(mock, start, send, status):
    mock.cloud.faults = Faults(recognize_status=status)
    check_error(send(start()), 503, "cloud_unavailable")


def test_the_cloud_refuses_the_token(mock, start, send):
    mock.cloud.faults = Faults(recognize_status=401)
    response = send(start())
    check_error(response, 401, "unauthorized")
    assert response.headers["www-authenticate"] == "Bearer"


def test_a_slow_cloud_does_not_block_the_node(mock, start, send, auth):
    """The photos that wait for the cloud leave their place in the queue."""
    mock.cloud.faults = Faults(recognize_delay_s=1.5)
    edge = start(MAX_PENDING="2")
    full(edge)
    with ThreadPoolExecutor(6) as pool:
        slow = []
        for number in range(6):
            data = metadata(request_id=REQUEST_ID[:-1] + str(number))
            slow.append(pool.submit(send, edge, data))
            wait_until(lambda expected=number + 1: len(mock.cloud.received) == expected)
        response = send(edge, photo=mock.cloud.images["arena-01"])
        assert response.json()["resolved_by"] == "edge"
        assert response.elapsed.total_seconds() < 1
        assert {future.result().json()["status"] for future in slow} == {"unknown"}


# --- A cloud that does not follow the contract


def answer(**changes) -> str:
    result = {"request_id": REQUEST_ID, "status": "unknown", "resolved_by": "cloud", "artwork": None}
    return json.dumps(result | changes)


@pytest.mark.parametrize(
    "wrong",
    [
        Response("<html>Sign in</html>", media_type="text/html"),
        Response("[]"),
        Response(answer(status="found")),
        Response(answer(request_id="00000000-0000-4000-8000-000000000000")),
        Response(status_code=204),
        Response(status_code=307, headers={"Location": "/other"}),
    ],
    ids=["page", "list", "status", "request", "empty", "redirect"],
)
def test_a_wrong_answer(start, send, wrong):
    paths = []
    app = FastAPI()

    @app.post("/{path:path}")
    async def recognize(path: str, request: Request) -> Response:
        await request.body()
        paths.append(path)
        return wrong

    other = Server(app)
    try:
        check_error(send(start(CLOUD_URL=other.url)), 503, "cloud_unavailable")
        assert [path for path in paths if "sync" not in path] == ["v1/recognize"]  # The redirect is not followed.
    finally:
        other.stop()


def test_a_minimal_answer_is_completed(start, send):
    app = FastAPI()

    @app.post("/v1/recognize")
    async def recognize(request: Request) -> Response:
        await request.body()
        return Response(answer(), media_type="application/json")

    other = Server(app)
    try:
        metrics = send(start(CLOUD_URL=other.url)).json()["metrics"]
        assert list(metrics) == ["edge_ms"]
    finally:
        other.stop()


@pytest.mark.parametrize("reads", [True, False], ids=["after the photo", "before the photo"])
def test_the_connection_is_lost(start, send, reads):
    """In both cases the app can try the cloud directly: if the photo has arrived, it is not searched twice."""
    with socket.socket() as listener:
        listener.setsockopt(socket.SOL_SOCKET, socket.SO_RCVBUF, 4096)
        listener.bind(("127.0.0.1", 0))
        listener.listen()
        connections = []

        def serve() -> None:
            # The node also tries to register: every connection is treated in the same way.
            while True:
                try:
                    connection, _ = listener.accept()
                except OSError:
                    return
                connections.append(connection)
                if reads:
                    connection.settimeout(0.3)
                    try:
                        while connection.recv(65536):
                            pass
                    except OSError:
                        pass
                    connection.close()

        threading.Thread(target=serve, daemon=True).start()
        edge = start(CLOUD_URL=f"http://127.0.0.1:{listener.getsockname()[1]}", CLOUD_TIMEOUT_S="2")
        # Too big for the buffers of the network: without a reader the edge cannot finish to send it.
        response = send(edge, photo=PHOTO + bytes(4_900_000))
        check_error(response, 503, "cloud_unavailable")
        for connection in connections:
            connection.close()


# --- Logs


def test_the_logs_say_what_happened_and_nothing_personal(capsys, mock, start, send):
    setup_logs("rome", "INFO")
    edge = start()
    data = metadata(mode="on_site", location={"lat": 41.123456, "lon": 12.654321}, ocr_text="PRIVATE")
    send(edge, data)
    mock.cloud.faults = Faults(recognize_status=503)
    send(edge, data)
    output = capsys.readouterr().out
    lines = [json.loads(line) for line in output.splitlines() if REQUEST_ID in line]
    answered, refused = (next(line for line in lines if line["event"] == name) for name in ("cloud_answer", "cloud_unavailable"))
    assert (answered["result"], refused["reason"]) == ("unknown", "the cloud answered 503")
    assert answered["duration_ms"] > 0 and refused["duration_ms"] > 0
    for private in ("41.123456", "12.654321", "PRIVATE", "test-alice", "node-secret"):
        assert private not in output
