"""`POST /v1/recognize`: request, candidates, threshold and queue. The model is fake, see test_megaloc.py for the real one."""

import json
import socket
import threading
from concurrent.futures import ThreadPoolExecutor

import cv2
import httpx2
import numpy as np
import pytest
from contract import CONTRACTS, check_error, check_response, check_schema
from fake_model import fake_models
from mock_server import SAMPLE, Server, wait_until

from artlens_edge.api.app import create_app
from artlens_edge.api.upload import MAX_PHOTO_BYTES
from artlens_edge.config import load_settings
from artlens_edge.logs import setup_logs

ARENA, FOUNTAIN, TEMPLE = (f"art:{str(n) * 8}-{str(n) * 4}-4{str(n) * 3}-8{str(n) * 3}-{str(n) * 12}" for n in (1, 2, 3))
PATH = "/v1/recognize"
REQUEST_ID = "550e8400-e29b-41d4-a716-446655440000"
# One metre to the north, in degrees.
METRE = 1 / 111_195


def jpeg(seed: int = 0) -> bytes:
    pixels = np.random.default_rng(seed).integers(0, 256, (24, 32, 3), np.uint8)
    return cv2.imencode(".jpg", pixels)[1].tobytes()


PHOTO = jpeg()


def metadata(**changes) -> dict:
    return {"request_id": REQUEST_ID, "captured_at": "2026-12-28T10:00:00Z", "mode": "image_only"} | changes


def form(photo: bytes = PHOTO, data: dict | str | None = None) -> dict:
    data = metadata() if data is None else data
    text = data if isinstance(data, str) else json.dumps(data)
    return {"image": ("photo.jpg", photo, "image/jpeg"), "metadata": (None, text, "application/json")}


def at(card: dict, metres: float, **changes) -> dict:
    """A photo taken to the north of an artwork."""
    place = card["location"]
    location = {"lat": place["lat"] + metres * METRE, "lon": place["lon"], "accuracy_m": 0}
    return metadata(mode="on_site", location=location | changes)


@pytest.fixture
def look_like(app, cards, fill):
    """Choose how similar the photo is to every image of the catalogue."""
    fill(cards)

    def choose(**similarities: float) -> None:
        catalog = app.state.node.catalog.current
        ids = [reference.image_id.replace("-", "_") for reference in catalog.references()]
        assert set(similarities) <= set(ids)
        # The images of the catalogue become orthogonal, so each similarity can be chosen alone.
        catalog.edge_embeddings[:] = np.eye(*catalog.edge_embeddings.shape)
        vector = np.zeros(catalog.edge_embeddings.shape[1])
        vector[: len(ids)] = [similarities.get(name, 0) for name in ids]
        vector[-1] = np.sqrt(1 - (vector**2).sum())
        app.state.node.recognizer._model.known[PHOTO] = vector

    return choose


@pytest.fixture
def post(client, auth):
    def send(data: dict | None = None, photo: bytes = PHOTO):
        response = client.post(PATH, files=form(photo, data), headers=auth)
        check_response("post", PATH, response)
        return response

    return send


def found(response) -> str | None:
    """The artwork in the answer. None: the edge does not know it, so the cloud would be needed."""
    if response.status_code == 200:
        return response.json()["artwork"]["artwork_id"]
    check_error(response, 503, "cloud_unavailable")
    return None


# --- The answer


def test_recognized(look_like, post, cards):
    look_like(fountain_02=0.8, arena_01=0.5)
    answer = post().json()
    edge_ms = answer["metrics"].pop("edge_ms")
    assert answer == {
        "request_id": REQUEST_ID, "status": "recognized", "resolved_by": "edge",
        "artwork": cards[1] | {"references": []}, "reason": None, "metrics": {"cloud_ms": None},
    }  # fmt: skip
    assert 0 < edge_ms < 5000


def test_the_photo_of_a_reference_is_recognized(fill, cards, post):
    fill(cards)
    assert found(post(photo=(SAMPLE / "temple-02.jpg").read_bytes())) == TEMPLE
    assert found(post(photo=(SAMPLE / "tower-01.jpg").read_bytes())) is None  # Not in this catalogue.


def test_an_empty_node_recognizes_nothing(post, cards):
    assert found(post()) is None
    assert found(post(at(cards[0], 0))) is None


def test_the_threshold(look_like, post):
    # With the default values: 0.0463 + 6.8 * 0.0425 = 0.3353.
    look_like(arena_01=0.3352)
    assert found(post()) is None
    look_like(arena_01=0.3354)
    assert found(post()) == ARENA


def test_the_thresholds_come_from_the_configuration(env, cards, app, fill, look_like, post):
    look_like(arena_01=0.3)
    assert found(post()) is None
    app.state.node.recognizer._settings = load_settings(env | {"MIN_SCORE": "5"})
    assert found(post()) == ARENA
    app.state.node.recognizer._settings = load_settings(env | {"MIN_SCORE": "5", "SIMILARITY_DEVIATION": "0.1"})
    assert found(post()) is None


def test_the_best_image_of_every_artwork_counts(look_like, post):
    look_like(arena_01=0.5, arena_02=0.5, temple_02=0.51)
    assert found(post()) == TEMPLE


def test_with_the_same_score_the_answer_is_always_the_same(look_like, post):
    look_like(temple_01=0.6, fountain_01=0.6)
    assert found(post()) == FOUNTAIN


# --- The candidates


@pytest.mark.parametrize(
    ("metres", "accuracy_m", "expected"),
    [
        (999, 0, TEMPLE), (1001, 0, None), (1039, 40, TEMPLE), (1041, 40, None),
        # The error of the GPS adds at most 100 m, also when it is unknown.
        (1099, 100, TEMPLE), (1099, 5000, TEMPLE), (1101, 5000, None), (1099, None, TEMPLE), (1101, None, None),
    ],
)  # fmt: skip
def test_only_the_artworks_near_the_photo(look_like, post, cards, metres, accuracy_m, expected):
    look_like(temple_01=0.9)
    assert found(post(at(cards[2], metres, accuracy_m=accuracy_m))) == expected


def test_a_far_artwork_does_not_win_over_a_near_one(look_like, post, cards):
    look_like(temple_01=0.8, arena_01=0.5)
    assert found(post(at(cards[0], 10))) == ARENA
    assert found(post(metadata())) == TEMPLE


def test_without_a_reliable_position_the_whole_catalogue_is_searched(look_like, post, cards):
    look_like(temple_01=0.9)
    far = at(cards[2], 5000)
    assert found(post(far)) is None
    assert found(post(far | {"mode": "image_only"})) == TEMPLE
    assert found(post(far | {"location": None})) == TEMPLE


def test_the_compass_and_the_suggestions_exclude_nothing(look_like, post, cards):
    look_like(temple_01=0.9)
    for heading in (0, 180, 359.9):
        data = at(cards[2], 100) | {"heading_deg": heading, "heading_accuracy_deg": 1, "candidate_ids": [ARENA]}
        assert found(post(data)) == TEMPLE


def test_the_excluded_artworks_are_never_returned(look_like, post):
    look_like(temple_01=0.9, arena_01=0.35)
    assert found(post(metadata(excluded_ids=[TEMPLE]))) == ARENA
    assert found(post(metadata(excluded_ids=[TEMPLE, ARENA]))) is None
    assert found(post(metadata(excluded_ids=["wd:Q10285"]))) == TEMPLE  # Unknown here: nothing changes.


# --- The request


@pytest.mark.parametrize("name", ["on_site", "image_only", "retry"])
def test_the_examples_of_the_contract_are_accepted(look_like, post, name):
    look_like(arena_01=0.9)
    data = json.loads((CONTRACTS / "fixtures" / f"recognize_metadata_{name}.json").read_text(encoding="utf-8"))
    check_schema("RecognitionMetadata", data)
    response = post(data | {"new_field": "from a newer app"})
    assert found(response) == ARENA
    assert response.json()["request_id"] == data["request_id"]


@pytest.mark.parametrize(
    ("change", "reason"),
    [
        ({"request_id": "41.123456"}, "request_id"), ({"request_id": REQUEST_ID + "\n"}, "request_id"),
        ({"captured_at": "2026-12-28T10:00:00"}, "captured_at"), ({"mode": "museum"}, "mode"),
        ({"location": {"lat": 95.123456, "lon": 0}}, "location.lat"), ({"location": {"lat": 41}}, "location.lon"),
        ({"location": {"lat": 41, "lon": float("nan")}}, "location.lon"),
        ({"location": {"lat": 41, "lon": 12, "accuracy_m": -1}}, "accuracy_m"),
        ({"heading_deg": 360}, "heading_deg"), ({"excluded_ids": ["Colosseum"]}, "excluded_ids.0"),
        ({"excluded_ids": None}, "excluded_ids"),
    ],
)  # fmt: skip
def test_wrong_metadata(post, change, reason):
    response = post(metadata(**change))
    check_error(response, 400, "invalid_request")
    message = response.json()["error"]["message"]
    assert f"metadata.{reason}" in message or reason in message
    # The values may be personal data.
    assert "123456" not in message


@pytest.mark.parametrize("photo", [b"", b"GIF89a", b"\xff\xd8\xff", b"\xff\xd8\xff\xe0 not really a photo", PHOTO[:40]])
def test_a_photo_that_cannot_be_read(post, photo):
    check_error(post(photo=photo), 400, "invalid_request")


def test_a_photo_that_would_fill_the_memory(post):
    """A small file can declare a very big picture: here 60,000 x 60,000 pixels."""
    size = PHOTO.index(b"\xff\xc0") + 5
    check_error(post(photo=PHOTO[:size] + b"\xea\x60\xea\x60" + PHOTO[size + 4 :]), 400, "invalid_request")


def test_the_maximum_size(look_like, post):
    look_like(arena_01=0.9)
    # Bytes after the end of the picture are ignored by the decoder.
    assert post(photo=PHOTO + bytes(MAX_PHOTO_BYTES - len(PHOTO))).status_code == 503
    check_error(post(photo=PHOTO + bytes(MAX_PHOTO_BYTES - len(PHOTO) + 1)), 413, "image_too_large")
    check_error(post(photo=PHOTO + bytes(MAX_PHOTO_BYTES * 2)), 413, "image_too_large")
    check_error(post(photo=PHOTO + bytes(MAX_PHOTO_BYTES * 5)), 413, "image_too_large")


def raw(*parts: bytes, end: bytes = b"--\r\n") -> bytes:
    return b"".join(b"--xyz\r\n" + part + b"\r\n" for part in parts) + b"--xyz" + end


IMAGE_PART = b'Content-Disposition: form-data; name="image"; filename="a.jpg"\r\nContent-Type: image/jpeg\r\n\r\n' + PHOTO
METADATA_PART = b'Content-Disposition: form-data; name="metadata"\r\n\r\n' + json.dumps(metadata()).encode()


@pytest.mark.parametrize(
    ("body", "content_type", "status"),
    [
        (raw(IMAGE_PART, METADATA_PART), "multipart/form-data; boundary=xyz", 200),
        (raw(METADATA_PART, IMAGE_PART), 'Multipart/Form-Data; charset=utf-8; boundary="xyz"', 200),
        # As the HTTP library of the app writes it: more headers, in lower case.
        (
            raw(b"content-length: 9\r\n" + IMAGE_PART.replace(b"Content", b"content"), METADATA_PART),
            "multipart/form-data; boundary=xyz", 200,
        ),
        (b"text before\r\n" + raw(IMAGE_PART, METADATA_PART) + b"text after", "multipart/form-data; boundary=xyz", 200),
        (raw(IMAGE_PART), "multipart/form-data; boundary=xyz", 400),
        (raw(METADATA_PART), "multipart/form-data; boundary=xyz", 400),
        (raw(IMAGE_PART, IMAGE_PART, METADATA_PART), "multipart/form-data; boundary=xyz", 400),
        (raw(IMAGE_PART, METADATA_PART, b"no headers"), "multipart/form-data; boundary=xyz", 400),
        (raw(IMAGE_PART, METADATA_PART, end=b""), "multipart/form-data; boundary=xyz", 400),
        (raw(IMAGE_PART, METADATA_PART), "multipart/form-data; boundary=other", 400),
        (raw(IMAGE_PART, METADATA_PART), "multipart/form-data", 400),
        (raw(IMAGE_PART, METADATA_PART), "image/jpeg", 400),
        (b"", "multipart/form-data; boundary=xyz", 400),
        (json.dumps(metadata()).encode(), "application/json", 400),
    ],
)  # fmt: skip
def test_the_form(look_like, client, auth, body, content_type, status):
    look_like(arena_01=0.9)
    response = client.post(PATH, content=body, headers=auth | {"Content-Type": content_type})
    assert response.status_code == status
    check_response("post", PATH, response)


def test_the_photo_arrives_unchanged(app, client, auth, monkeypatch):
    """Also when it contains line breaks and something that looks like a separator."""
    noise = np.random.default_rng(3).bytes(20_000)
    photo = PHOTO + b"\r\n--\r\n\n\r--xy\r\n\r\n" + noise + b"\r\n"
    received = []
    model = app.state.node.recognizer._model
    monkeypatch.setattr(model, "embed", lambda image: received.append(image) or np.zeros(8448, "<f4").tobytes())
    client.post(PATH, files=form(photo), headers=auth)
    assert received == [photo]


def test_the_token_is_checked_first(client):
    for headers in ({}, {"Authorization": "Bearer wrong"}):
        response = client.post(PATH, content=b"anything", headers=headers)
        check_error(response, 401, "unauthorized")
        check_response("post", PATH, response)


# --- Logs


def test_the_log_has_the_identifier_of_the_app_and_nothing_personal(look_like, post, cards, capsys):
    setup_logs("rome", "DEBUG")
    look_like(arena_01=0.9)
    post(at(cards[0], 11.1) | {"ocr_text": "PRIVATE"})
    output = capsys.readouterr().out
    recognition, request = [json.loads(line) for line in output.splitlines() if '"event": "re' in line]
    assert recognition["request_id"] == request["request_id"] == REQUEST_ID
    assert (recognition["recognized"], recognition["model"], recognition["candidates"]) == (True, "megaloc-322", 2)
    best = {"artwork_id": ARENA, "name": cards[0]["name"], "similarity": 0.9, "points": None, "score": 20.09}
    assert (recognition["best"][0], recognition["min_score"]) == (best, 6.8)
    assert recognition["model_ms"] >= 0 and recognition["wait_ms"] >= 0
    for private in ("41.8903", "12.4922", "PRIVATE", "test-alice"):
        assert private not in output


# --- Many requests, on a real port


class Gate:
    """A model that stops on every photo until the test opens the gate."""

    version = "megaloc-322"

    def __init__(self) -> None:
        self.open = threading.Event()
        self.running = self.most_running = 0

    def embed(self, image: bytes) -> bytes:
        self.running += 1
        self.most_running = max(self.most_running, self.running)
        assert self.open.wait(10)
        self.running -= 1
        return np.zeros(8448, "<f4").tobytes()


@pytest.fixture
def server(env, tmp_path):
    app = create_app(load_settings(env | {"MAX_PENDING": "3", "CLOUD_URL": "http://127.0.0.1:9"}), fake_models())
    gate = app.state.node.recognizer._model = Gate()
    server = Server(app)
    yield server
    gate.open.set()
    server.stop()


def test_a_busy_node_refuses_at_once_and_stays_alive(server, auth):
    recognizer = server._app.state.node.recognizer

    def send() -> httpx2.Response:
        return httpx2.post(server.url + PATH, files=form(), headers=auth, timeout=20)

    with ThreadPoolExecutor(3) as pool:
        accepted = [pool.submit(send) for _ in range(3)]
        wait_until(lambda: recognizer._pending == 3)
        for _ in range(5):
            refused = send()
            check_error(refused, 429, "busy")
            check_response("post", PATH, refused)
            assert refused.elapsed.total_seconds() < 1
        assert httpx2.get(server.url + "/v1/health").status_code == 200
        assert httpx2.get(server.url + "/v1/artworks?lat=1&lon=1", headers=auth).status_code == 200
        recognizer._model.open.set()
        # The refused ones have not disturbed those already in the queue.
        assert [found(future.result()) for future in accepted] == [None] * 3
    assert (recognizer._pending, recognizer._model.most_running) == (0, 1)
    assert found(send()) is None  # There is room again.


def test_an_error_frees_the_place_in_the_queue(server, auth):
    server._app.state.node.recognizer._model = fake_models().edge
    for _ in range(5):
        response = httpx2.post(server.url + PATH, files=form(b"\xff\xd8\xff broken"), headers=auth)
        check_error(response, 400, "invalid_request")


def test_a_phone_that_leaves_during_the_upload(server, auth, capsys):
    setup_logs("rome", "INFO")
    with socket.create_connection(("127.0.0.1", server.port)) as connection:
        head = f"POST {PATH} HTTP/1.1\r\nHost: edge\r\nAuthorization: {auth['Authorization']}\r\n"
        connection.sendall((head + "Content-Length: 100000\r\n\r\nonly the beginning").encode())
    lines = []

    def left() -> bool:
        lines.extend(json.loads(line) for line in capsys.readouterr().out.splitlines())
        return any(line.get("route") == PATH for line in lines)

    wait_until(left)
    assert [line["event"] for line in lines if line["event"] != "sync_failed"] == ["client_disconnected", "request"]
    assert "traceback" not in json.dumps(lines)
