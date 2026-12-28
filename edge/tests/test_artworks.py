import base64
import json

import cv2
import numpy as np
import pytest
from contract import check_error, check_response
from fake_model import FakeModel
from mock_server import SAMPLE

from artlens_edge.catalog.distance import distance_m
from artlens_edge.catalog.models import Artwork, Point
from mock_cloud.state import MockCloud, Registration

ARENA = {"lat": 41.8902, "lon": 12.4922}
NAMES = ["Sample arena (Rome)", "Sample fountain (Rome)", "Sample temple (Rome)"]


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
    store, images = app.state.catalog, MockCloud(SAMPLE).images

    def apply(cards: list[dict], version: int = 1) -> None:
        artworks = [Artwork.model_validate(card) for card in cards]
        for artwork in artworks:
            for reference in artwork.references:
                store.image_path(reference.sha256).write_bytes(images[reference.image_id.split("--")[0]])
        store.activate(store.prepare(version, artworks))

    return apply


@pytest.fixture
def get(client, auth):
    def request(**params) -> dict:
        response = client.get("/v1/artworks", params=ARENA | params, headers=auth)
        assert response.status_code == 200
        check_response("get", "/v1/artworks", response)
        return response.json()

    return request


def names(answer: dict) -> list[str]:
    return [card["name"] for card in answer["artworks"]]


def test_an_empty_node_answers_with_an_empty_list(get):
    assert get() == {
        "node_id": "rome", "catalog_version": 0, "embedding_version": "dinov2s-224-v1",
        "total_in_radius": 0, "artworks": [],
    }  # fmt: skip


def test_from_the_closest_and_only_in_the_radius(fill, cards, get):
    fill(cards[::-1], version=7)
    answer = get(radius_m=5000)
    assert (answer["catalog_version"], answer["total_in_radius"], names(answer)) == (7, 3, NAMES)
    # The fountain is 147 m from the arena, the temple 1573 m: the default radius is 300 m.
    assert names(get()) == NAMES[:2]
    assert names(get(radius_m=146)) == NAMES[:1]
    assert names(get(radius_m=148)) == NAMES[:2]
    # From another point the order changes, and far away there is nothing.
    assert names(get(lat=41.8986, lon=12.4769, radius_m=5000)) == [NAMES[2], NAMES[0], NAMES[1]]
    assert get(lat=1.35, lon=103.82)["total_in_radius"] == 0


def test_the_limit_does_not_change_the_total(fill, cards, get):
    fill(cards)
    answer = get(radius_m=5000, limit=1)
    assert (answer["total_in_radius"], names(answer)) == (3, NAMES[:1])


def test_at_the_same_distance_the_order_is_always_the_same(fill, cards, get):
    for card in cards:
        card["location"] = ARENA
    fill([cards[2], cards[0], cards[1]])
    assert names(get()) == NAMES


def test_the_cards_have_embeddings_and_previews(fill, cards, get):
    cards[0]["period"] = "Unknown to the edge"
    fill(cards)
    card = get()["artworks"][0]
    assert {key: value for key, value in card.items() if key != "references"} == {
        key: value for key, value in cards[0].items() if key != "references"
    }
    image = (SAMPLE / "arena-02.jpg").read_bytes()
    reference = card["references"][1]
    assert base64.b64decode(reference["embedding_b64"]) == FakeModel().embed(image)
    assert reference["thumbnail_path"] == "/v1/references/arena-02/thumbnail"
    # Only the nodes can download the original images.
    assert "asset_path" not in reference


def test_at_most_four_references(fill, cards, get):
    first = cards[0]["references"][0]
    cards[0]["references"] = [first | {"image_id": f"arena-01--{n}"} for n in range(6)]
    fill(cards)
    ids = [reference["image_id"] for reference in get()["artworks"][0]["references"]]
    assert ids == [f"arena-01--{n}" for n in range(4)]


@pytest.mark.parametrize(
    "wrong", [{"lat": "nan"}, {"radius_m": 0}, {"radius_m": -1}, {"radius_m": "inf"}, {"limit": 0}, {"limit": 1.5}]
)
def test_invalid_parameters(client, auth, wrong):
    response = client.get("/v1/artworks", params=ARENA | wrong, headers=auth)
    check_error(response, 400, "invalid_request")
    check_response("get", "/v1/artworks", response)


def test_thumbnail(client, auth, fill, cards, app):
    fill(cards)
    path = "/v1/references/arena-01/thumbnail"
    check_error(client.get(path), 401, "unauthorized")
    response = client.get(path, headers=auth)
    check_response("get", "/v1/references/{image_id}/thumbnail", response)
    pixels = cv2.imdecode(np.frombuffer(response.content, np.uint8), cv2.IMREAD_COLOR)
    assert pixels.shape == (240, 320, 3)  # The original is 480 x 360.
    original = cv2.imread(str(SAMPLE / "arena-01.jpg"))
    expected = cv2.resize(original, (320, 240), interpolation=cv2.INTER_AREA)
    assert np.abs(pixels.astype(int) - expected).mean() < 4  # Colours not swapped, only the JPEG loss.


def test_a_removed_artwork_has_no_catalogue_entry_and_no_preview(client, auth, fill, cards, get, app):
    fill(cards)
    path = "/v1/references/arena-01/thumbnail"
    assert client.get(path, headers=auth).status_code == 200
    removed = app.state.catalog.image_path(cards[0]["references"][0]["sha256"])
    fill(cards[1:], version=2)
    assert not removed.exists()
    check_error(client.get(path, headers=auth), 404, "not_found")
    assert names(get(radius_m=5000)) == NAMES[1:]
    # The file of an image still in the catalogue is missing: the same answer, not a failure.
    app.state.catalog.image_path(cards[1]["references"][0]["sha256"]).unlink()
    check_error(client.get("/v1/references/fountain-01/thumbnail", headers=auth), 404, "not_found")


def test_the_answer_is_as_big_as_the_contract_says(client, auth, fill, cards):
    template = json.dumps(cards[0])
    many = []
    for n in range(50):
        card = json.loads(template) | {"artwork_id": f"wd:Q{n + 1}"}
        card["references"] = [card["references"][0] | {"image_id": f"arena-01--{n}-{k}"} for k in range(4)]
        many.append(card)
    fill(many)
    response = client.get("/v1/artworks", params=ARENA, headers=auth)
    assert 400_000 < len(response.content) < 600_000


@pytest.mark.parametrize(
    ("a", "b", "expected", "tolerance"),
    [
        ((41.8902, 12.4922), (41.8902, 12.4922), 0, 0),
        ((41.8902, 12.4922), (41.8912, 12.4922), 111.2, 0.1),
        ((41.8902, 12.4922), (48.8584, 2.2945), 1_108_000, 5_000),
        ((0, 179.9995), (0, -179.9995), 111.2, 0.1),  # Across the date line.
        ((0, 0), (0, 180), 20_015_000, 1_000),
        ((90, 0), (-90, 77), 20_015_000, 1_000),
    ],
)
def test_distance(a, b, expected, tolerance):
    a, b = Point(lat=a[0], lon=a[1]), Point(lat=b[0], lon=b[1])
    assert distance_m(a, b) == pytest.approx(expected, abs=tolerance)
    assert distance_m(a, b) == distance_m(b, a)
