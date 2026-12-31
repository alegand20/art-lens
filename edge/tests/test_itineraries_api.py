"""The itineraries as the phone reads them from the node."""

import json

import pytest
from contract import CONTRACTS, check_error, check_response
from fake_model import fake_models
from fastapi.testclient import TestClient
from mock_server import SAMPLE, MockServer, wait_until

from artlens_edge.api.app import create_app
from artlens_edge.config import load_settings
from artlens_edge.itineraries.models import Itinerary
from artlens_edge.logs import setup_logs
from mock_cloud.state import MockCloud, Registration

LIST, DETAIL = "/v1/itineraries", "/v1/itineraries/{itinerary_id}"
MONUMENTS, PAINTINGS = "Sample monuments", "Sample paintings"
ARENA = {"lat": 41.8902, "lon": 12.4922}
MUSEUM = {"lat": 41.9003, "lon": 12.4829}


@pytest.fixture
def itineraries() -> list[dict]:
    """The two of Rome, as the cloud sends them: monuments, then paintings."""
    cloud = MockCloud(SAMPLE)
    area = {"center": ARENA, "radius_m": 10000, "base_url": "https://a.example.org", "compute_level": 1}
    cloud.register("rome", Registration(**area))
    return cloud.sync_itineraries("rome", None)["itineraries"]


@pytest.fixture
def fill(app):
    """Put some itineraries in the node without a synchronization."""

    def apply(itineraries: list[dict], version: int = 1) -> None:
        app.state.node.itineraries.replace(version, [Itinerary.model_validate(item) for item in itineraries])

    return apply


@pytest.fixture
def get(client, auth):
    def request(itinerary_id: str | None = None, status: int = 200, **params) -> dict:
        path = LIST if itinerary_id is None else f"{LIST}/{itinerary_id}"
        response = client.get(path, params=params, headers=auth)
        assert response.status_code == status
        check_response("get", LIST if itinerary_id is None else DETAIL, response)
        return response.json()

    return request


def titles(answer: dict) -> list[str]:
    return [itinerary["title"] for itinerary in answer["itineraries"]]


def copy(itinerary: dict, number: int, **changes) -> dict:
    return itinerary | {"itinerary_id": f"{number:08d}-0000-4000-8000-000000000000"} | changes


def test_an_empty_node_answers_with_an_empty_list(get):
    assert get() == {"itineraries": []}
    assert get(**ARENA) == {"itineraries": []}


def test_the_list_has_the_numbers_in_place_of_the_stops(fill, itineraries, get):
    itineraries[0]["note"] = "Unknown to the edge"
    fill(itineraries)
    monuments, paintings = get()["itineraries"]
    expected = {key: value for key, value in itineraries[0].items() if key != "stops"}
    assert monuments == expected | {"stop_count": 3, "artwork_count": 3}
    assert (paintings["stop_count"], paintings["artwork_count"]) == (2, 4)


def test_from_the_closest_centre(fill, itineraries, get):
    fill(itineraries)
    assert titles(get(**ARENA)) == [MONUMENTS, PAINTINGS]
    assert titles(get(**MUSEUM)) == [PAINTINGS, MONUMENTS]
    # Far away they are all there: the area of the node has already chosen them.
    assert len(titles(get(lat=1.35, lon=103.82))) == 2


def test_the_equator_is_a_position_too(fill, itineraries, get):
    far = copy(itineraries[0], 1, title="A far one", center={"lat": 50, "lon": 0})
    fill([far, copy(itineraries[0], 2, title="B close one", center={"lat": 1, "lon": 0})])
    assert titles(get(lat=0, lon=0)) == ["B close one", "A far one"]


def test_by_title_without_a_position(fill, itineraries, get):
    names = ["sculture", "Chiese romaniche", "Fontane", "capolavori"]
    fill([copy(itineraries[0], n, title=name) for n, name in enumerate(names)])
    assert titles(get()) == ["capolavori", "Chiese romaniche", "Fontane", "sculture"]


@pytest.mark.parametrize("position", [{}, ARENA])
def test_with_the_same_title_and_centre_the_order_is_always_the_same(fill, itineraries, get, position):
    copies = [copy(itineraries[0], number) for number in (3, 1, 2)]
    fill(copies)
    expected = [copies[n]["itinerary_id"] for n in (1, 2, 0)]
    assert [itinerary["itinerary_id"] for itinerary in get(**position)["itineraries"]] == expected


def test_at_most_fifty(fill, itineraries, get):
    fill([copy(itineraries[0], n, center={"lat": 41 + n / 100, "lon": 12}) for n in range(60)])
    closest = get(lat=42, lon=12)["itineraries"]
    assert len(closest) == 50
    assert closest[0]["center"]["lat"] == 41.59


@pytest.mark.parametrize(
    "wrong",
    [
        {"lat": 41.8902},
        {"lon": 12.4922},
        ARENA | {"lat": 90.5},
        ARENA | {"lon": -181},
        ARENA | {"lat": "nan"},
        ARENA | {"lat": ""},
    ],
)
def test_an_invalid_position(fill, itineraries, get, wrong):
    fill(itineraries)
    error = get(status=400, **wrong)["error"]
    assert error["code"] == "invalid_request"
    assert not any(str(value) in error["message"] for value in wrong.values() if value not in ("", "nan"))


def test_the_detail_is_the_one_of_the_cloud(fill, itineraries, get):
    itineraries[1]["stops"][0]["artworks"][0]["period"] = "Unknown to the edge"
    fill(itineraries)
    for itinerary in itineraries:
        assert get(itinerary["itinerary_id"]) == itinerary
    assert get(itineraries[0]["itinerary_id"].upper()) == itineraries[0]


def test_the_examples_of_the_contract(fill, get):
    detail = json.loads((CONTRACTS / "fixtures/itinerary.json").read_text(encoding="utf-8"))
    listed = json.loads((CONTRACTS / "fixtures/itineraries.json").read_text(encoding="utf-8"))["itineraries"]
    fill([detail])
    assert get(detail["itinerary_id"]) == detail
    assert get()["itineraries"] == [item for item in listed if item["itinerary_id"] == detail["itinerary_id"]]


def test_an_itinerary_that_is_not_there(fill, itineraries, get):
    fill(itineraries)
    removed = itineraries[0]["itinerary_id"]
    assert get("99999999-9999-4999-8999-999999999999", status=404)["error"]["code"] == "not_found"
    assert get("monuments", status=400)["error"]["code"] == "invalid_request"
    fill(itineraries[1:], version=2)
    assert get(removed, status=404)["error"]["code"] == "not_found"
    assert titles(get()) == [PAINTINGS]


@pytest.mark.parametrize("path", [LIST, f"{LIST}/aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa", f"{LIST}/monuments"])
def test_only_for_the_users_and_when_the_node_is_ready(app, client, auth, path):
    check_error(client.get(path), 401, "unauthorized")
    app.state.node = None
    check_error(client.get(path), 401, "unauthorized")
    check_error(client.get(path, headers=auth), 503, "unavailable")


def test_the_position_is_not_in_the_logs(fill, itineraries, client, auth, capsys):
    fill(itineraries)
    setup_logs("rome", "INFO")
    itinerary_id = itineraries[0]["itinerary_id"]
    client.get(LIST, params={"lat": 41.123456, "lon": 12.654321}, headers=auth)
    client.get(LIST, params={"lat": 41.123456}, headers=auth)
    client.get(LIST, params={"lat": 41.123456, "lon": 912.654321}, headers=auth)
    client.get(f"{LIST}/{itinerary_id}", headers=auth)
    output = capsys.readouterr().out
    lines = [json.loads(line) for line in output.splitlines()]
    requests = [(line["route"], line["status"]) for line in lines if line["event"] == "request"]
    assert requests == [(LIST, 200), (LIST, 400), (LIST, 400), (DETAIL, 200)]
    # Not even which itinerary a user is reading.
    assert not any(text in output for text in ("123456", "654321", itinerary_id, "test-alice"))


def test_from_the_cloud_to_the_phone_also_when_the_cloud_is_off(env, auth):
    server = MockServer()
    settings = load_settings(env | {"CLOUD_URL": server.url, "SYNC_INTERVAL_S": "0.05"})
    try:
        with TestClient(create_app(settings, fake_models()), headers=auth) as client:
            wait_until(lambda: titles(client.get(LIST).json()) == [MONUMENTS, PAINTINGS])
            before = client.get(LIST).json()
            server.cloud.itineraries.pop(0)
            wait_until(lambda: titles(client.get(LIST).json()) == [PAINTINGS])
    finally:
        server.stop()
    with TestClient(create_app(settings, fake_models()), headers=auth) as client:
        assert client.get(LIST).json()["itineraries"] == before["itineraries"][1:]
        detail = client.get(f"{LIST}/{before['itineraries'][1]['itinerary_id']}")
        check_response("get", DETAIL, detail)
        assert len(detail.json()["stops"][0]["artworks"]) == 3
