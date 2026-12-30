"""The mock must follow the contract, otherwise the tests of the synchronization prove nothing."""

import base64
import json
from hashlib import sha256

import pytest
from contract import CONTRACTS, check_error, check_response, check_schema
from fastapi.testclient import TestClient
from jsonschema import ValidationError
from mock_server import SAMPLE

from mock_cloud.app import create_app
from mock_cloud.state import MockCloud, Point, distance_m

ARENA = "art:11111111-1111-4111-8111-111111111111"
ROME = {"center": {"lat": 41.8902, "lon": 12.4922}, "radius_m": 10000, "base_url": "https://a.example.org", "compute_level": 1}
ENTRY = json.loads((CONTRACTS / "fixtures/history_entry.json").read_text(encoding="utf-8"))
NODES, NODE, SYNC, ASSET = "/v1/nodes", "/v1/nodes/{node_id}", "/v1/nodes/{node_id}/sync", "/v1/assets/{image_id}"
ITINERARIES = "/v1/nodes/{node_id}/itineraries/sync"


@pytest.fixture
def cloud() -> TestClient:
    return TestClient(create_app(MockCloud(SAMPLE)), headers={"Authorization": "Bearer node-secret"})


def sync(cloud, node_id="rome", version=None):
    response = cloud.post(f"/v1/nodes/{node_id}/sync", json={"applied_version": version})
    check_response("post", SYNC, response)
    return response


def test_registration_and_catalogue_of_the_area(cloud):
    check_error(sync(cloud), 404, "not_found")
    response = cloud.put("/v1/nodes/rome", json=ROME)
    check_response("put", NODE, response)
    assert response.status_code == 204

    answer = sync(cloud).json()
    assert (answer["catalog_version"], answer["unchanged"]) == (1, False)
    assert [card["name"] for card in answer["artworks"]] == [
        "Sample arena (Rome)", "Sample fountain (Rome)", "Sample temple (Rome)",
    ]  # fmt: skip
    for card in answer["artworks"]:
        for reference in card["references"]:
            image = cloud.get(reference["asset_path"])
            check_response("get", ASSET, image)
            assert sha256(image.content).hexdigest() == reference["sha256"]

    # Registering again changes nothing.
    cloud.put("/v1/nodes/rome", json=ROME)
    assert sync(cloud, version=1).json() | {"node_id": ""} == {
        "node_id": "", "catalog_version": 1, "unchanged": True, "artworks": [],
    }  # fmt: skip


def test_the_version_grows_only_when_the_node_is_affected(cloud):
    cloud.put("/v1/nodes/rome", json=ROME)
    cloud.put("/v1/nodes/ocean", json=ROME | {"center": {"lat": 0, "lon": 0}})
    empty = sync(cloud, "ocean").json()
    assert (empty["catalog_version"], empty["unchanged"], empty["artworks"]) == (0, False, [])
    assert sync(cloud).json()["catalog_version"] == 1

    assert cloud.delete(f"/mock/artworks/{ARENA}").status_code == 204
    changed = sync(cloud, version=1).json()
    assert (changed["catalog_version"], len(changed["artworks"])) == (2, 2)
    assert cloud.put(f"/mock/artworks/{ARENA}").status_code == 204
    assert len(sync(cloud, version=2).json()["artworks"]) == 3
    assert sync(cloud, "ocean").json()["catalog_version"] == 0
    check_error(cloud.delete("/mock/artworks/unknown"), 404, "not_found")


def sync_itineraries(cloud, node_id="rome", version=None):
    response = cloud.post(f"/v1/nodes/{node_id}/itineraries/sync", json={"applied_version": version})
    check_response("post", ITINERARIES, response)
    return response


def test_the_itineraries_of_a_node(cloud):
    check_error(sync_itineraries(cloud), 404, "not_found")
    cloud.put("/v1/nodes/rome", json=ROME)
    answer = sync_itineraries(cloud).json()
    assert (answer["itineraries_version"], answer["unchanged"]) == (1, False)
    monuments, paintings = answer["itineraries"]
    assert [len(stop["artworks"]) for stop in monuments["stops"] + paintings["stops"]] == [1, 1, 1, 3, 1]
    museum = paintings["stops"][0]
    # One of the paintings has no position of its own.
    assert all(card["location"] == museum["location"] and card["node_id"] == "rome" for card in museum["artworks"])
    # Without images they are not in the catalogue of the node.
    assert not {card["artwork_id"] for card in museum["artworks"]} & {
        card["artwork_id"] for card in sync(cloud).json()["artworks"]
    }

    same = sync_itineraries(cloud, version=1).json()
    assert (same["itineraries_version"], same["unchanged"], same["itineraries"]) == (1, True, [])
    assert sync_itineraries(cloud).json() == answer  # `null` always asks for everything.


def test_the_version_of_the_itineraries_follows_their_artworks(cloud):
    cloud.put("/v1/nodes/rome", json=ROME)
    # Only one of the two itineraries has all its stops in this area.
    cloud.put("/v1/nodes/centre", json=ROME | {"radius_m": 1450})
    cloud.put("/v1/nodes/ocean", json=ROME | {"center": {"lat": 0, "lon": 0}})
    for node_id, titles in {"rome": ["Sample monuments", "Sample paintings"], "centre": ["Sample paintings"]}.items():
        itineraries = sync_itineraries(cloud, node_id).json()["itineraries"]
        assert [itinerary["title"] for itinerary in itineraries] == titles
    empty = sync_itineraries(cloud, "ocean").json()
    assert (empty["itineraries_version"], empty["unchanged"], empty["itineraries"]) == (0, False, [])

    cloud.delete(f"/mock/artworks/{ARENA}")
    changed = sync_itineraries(cloud, version=1).json()
    assert (changed["itineraries_version"], len(changed["itineraries"][0]["stops"])) == (2, 2)
    assert sync_itineraries(cloud, "centre", 1).json()["unchanged"]


def test_problems_of_the_itineraries(cloud, tmp_path):
    cloud.put("/v1/nodes/rome", json=ROME)
    for status, code in ((404, "not_found"), (503, "unavailable")):
        cloud.put("/mock/faults", json={"itineraries_status": status})
        check_error(sync_itineraries(cloud), status, code)
        assert sync(cloud).status_code == 200
    cloud.put("/mock/faults", json={"invalid_itinerary": True})
    broken = cloud.post("/v1/nodes/rome/itineraries/sync", json={"applied_version": 1}).json()
    assert (broken["unchanged"], len(broken["itineraries"])) == (False, 3)
    with pytest.raises(ValidationError):
        check_schema("ItinerarySyncResponse", broken)
    cloud.put("/mock/faults", json={})
    assert sync_itineraries(cloud, version=1).json()["unchanged"]
    check_error(TestClient(cloud.app).post("/v1/nodes/rome/itineraries/sync", json={}), 401, "unauthorized")

    # A folder with only the artworks.
    (tmp_path / "artworks.json").write_text("[]")
    other = TestClient(create_app(MockCloud(tmp_path)), headers={"Authorization": "Bearer node-secret"})
    other.put("/v1/nodes/rome", json=ROME)
    assert sync_itineraries(other).json()["itineraries"] == []


def test_two_nodes_in_the_same_area_get_the_same_artworks(cloud):
    cloud.put("/v1/nodes/rome-b", json=ROME)
    cloud.put("/v1/nodes/rome-a", json=ROME)
    first, second = sync(cloud, "rome-a").json(), sync(cloud, "rome-b").json()
    assert first["artworks"] == second["artworks"]
    assert {card["node_id"] for card in first["artworks"]} == {"rome-a"}


def test_the_app_finds_the_nodes(cloud):
    def names(**place) -> list[str]:
        response = cloud.get(NODES, params=place)
        check_response("get", NODES, response)
        return [node["node_id"] for node in response.json()["nodes"]]

    assert names() == names(lat=41.89, lon=12.49) == []
    near, far = {"lat": 41.9, "lon": 12.5}, {"lat": 41.95, "lon": 12.5}
    nodes = {
        "new-york": {"center": {"lat": 40.758, "lon": -73.9855}, "compute_level": 2},
        "rome-far": {"center": far}, "rome-near": {"center": near},
        "rome-gpu": {"center": far, "compute_level": 2},
        # The closest and most powerful, but it does not reach the place.
        "small": {"center": {"lat": 41.891, "lon": 12.49}, "radius_m": 50, "compute_level": 2},
    }  # fmt: skip
    for node_id, changes in nodes.items():
        cloud.put(f"/v1/nodes/{node_id}", json=ROME | changes)
    assert set(names()) == set(nodes)
    assert names(lat=41.89, lon=12.49) == ["rome-gpu", "rome-near", "rome-far", "small", "new-york"]
    assert names(lat=40.75, lon=-73.98)[0] == "new-york"

    sync(cloud, "rome-near")
    seen = {node["node_id"]: node for node in cloud.get(NODES).json()["nodes"]}
    assert seen["rome-far"] == {
        "node_id": "rome-far", "center": far, "radius_m": 10000, "base_url": "https://a.example.org",
        "last_seen": None, "enabled": True,
    }  # fmt: skip
    assert seen["rome-near"]["last_seen"] is not None

    for wrong in ({"lat": 41.89}, {"lon": 12.49}, {"lat": 91, "lon": 0}, {"lat": "nan", "lon": 0}):
        check_error(cloud.get(NODES, params=wrong), 400, "invalid_request")
    check_error(TestClient(cloud.app).get(NODES), 401, "unauthorized")


def test_errors_follow_the_contract(cloud):
    no_token = TestClient(cloud.app).put("/v1/nodes/rome", json=ROME)
    check_error(no_token, 401, "unauthorized")
    response = cloud.put("/v1/nodes/rome", json=ROME | {"compute_level": 0})
    check_error(response, 400, "invalid_request")
    check_error(cloud.get("/v1/assets/unknown"), 404, "not_found")

    cloud.put("/mock/faults", json={"register_status": 403, "sync_status": 503, "asset_status": 503})
    check_error(cloud.put("/v1/nodes/rome", json=ROME), 403, "forbidden")
    check_error(sync(cloud), 503, "unavailable")
    check_error(cloud.get("/v1/assets/arena-01"), 503, "unavailable")
    cloud.put("/mock/faults", json={})
    assert cloud.get("/v1/assets/arena-01").status_code == 200
    assert cloud.get("/mock/state").json()["nodes"] == {}


def test_distance():
    rome, paris = Point(lat=41.8902, lon=12.4922), Point(lat=48.8584, lon=2.2945)
    assert distance_m(rome, rome) == 0
    assert distance_m(rome, paris) == pytest.approx(1_108_000, rel=0.01)
    assert distance_m(rome, Point(lat=41.8912, lon=12.4922)) == pytest.approx(111.2, abs=0.1)


def test_recognition(cloud):
    recognize, outcome = "/v1/recognize", "/v1/recognitions/{request_id}"
    request = {"request_id": "550e8400-e29b-41d4-a716-446655440000", "captured_at": "2026-12-28T10:00:00Z"}

    def send(**changes) -> dict:
        data = json.dumps(request | {"mode": "image_only"} | changes)
        files = {"image": ("photo.jpg", b"\xff\xd8\xff", "image/jpeg"), "metadata": (None, data, "application/json")}
        response = cloud.post(recognize, files=files)
        check_response("post", recognize, response)
        return response.json()

    path = f"/v1/recognitions/{request['request_id']}"
    check_error(cloud.get(path), 404, "not_found")
    assert send()["status"] == "unknown"
    assert cloud.put("/mock/recognition", json={"status": "recognized"}).status_code == 400
    assert cloud.put("/mock/recognition", json={"status": "recognized", "artwork_id": "wd:Q1"}).status_code == 404
    assert cloud.put("/mock/recognition", json={"status": "recognized", "artwork_id": ARENA}).status_code == 200

    # The same request is not searched again, a new one is.
    assert send()["status"] == "unknown"
    check_response("get", outcome, cloud.get(path))
    assert cloud.get(path).json()["status"] == "unknown"
    new = send(request_id="550e8400-e29b-41d4-a716-446655440001")
    assert (new["status"], new["artwork"]["artwork_id"], new["artwork"]["node_id"]) == ("recognized", ARENA, None)
    assert send(request_id="550e8400-e29b-41d4-a716-446655440002", excluded_ids=[ARENA])["status"] == "unknown"
    # Another user does not see it.
    assert cloud.get(path, headers={"Authorization": "Bearer test-bob"}).status_code == 404


def test_history(cloud):
    pages, entries = "/v1/history", "/v1/history/{request_id}"
    names = [f"550e8400-e29b-41d4-a716-44665544000{number}" for number in range(3)]

    def page(client=cloud, **options) -> dict:
        response = client.get(pages, params=options)
        check_response("get", pages, response)
        return response.json()

    assert page() == {"items": [], "next_cursor": None}
    # The most recent first, whatever the order of arrival. Repeating a call does not create duplicates.
    for number in (1, 2, 0, 1):
        body = ENTRY | {"recognized_at": f"2026-12-27T10:00:0{number}Z"}
        response = cloud.put(f"{pages}/{names[number]}", json=body)
        check_response("put", entries, response)
        assert response.status_code == 204
    assert [item["request_id"] for item in page()["items"]] == names[::-1]
    assert page()["items"][2] == ENTRY | {"request_id": names[0], "recognized_at": "2026-12-27T10:00:00Z"}
    first = page(limit=2)
    second = page(limit=2, cursor=first["next_cursor"])
    assert [item["request_id"] for item in first["items"] + second["items"]] == names[::-1]
    assert second["next_cursor"] is None

    # An answer that arrives later replaces the proposal.
    cloud.put(f"{pages}/{names[2]}", json=ENTRY | {"status": "uncertain"})
    assert [item["status"] for item in page()["items"]].count("uncertain") == 1
    for _ in range(2):
        response = cloud.delete(f"{pages}/{names[2]}")
        check_response("delete", entries, response)
        assert response.status_code == 204
    assert len(page()["items"]) == 2

    for wrong in ({"status": "unknown"}, {"artwork": None}, {"mode": "photo"}, {"photo": "..."}):
        check_error(cloud.put(f"{pages}/{names[0]}", json=ENTRY | wrong), 400, "invalid_request")
    check_error(cloud.put(f"{pages}/not-a-uuid", json=ENTRY), 400, "invalid_request")
    check_error(cloud.get(pages, params={"cursor": "abc"}), 400, "invalid_request")
    check_error(TestClient(cloud.app).get(pages), 401, "unauthorized")


def test_the_history_belongs_to_the_user_and_not_to_the_token(cloud):
    def client(user: str, hour: int) -> TestClient:
        body = base64.urlsafe_b64encode(json.dumps({"sub": user, "iat": hour}).encode()).decode().rstrip("=")
        return TestClient(cloud.app, headers={"Authorization": f"Bearer e30.{body}.c2lnbmF0dXJl"})

    path = "/v1/history/550e8400-e29b-41d4-a716-446655440000"
    client("alice", 1).put(path, json=ENTRY)
    assert len(client("alice", 2).get("/v1/history").json()["items"]) == 1
    assert client("bob", 1).get("/v1/history").json()["items"] == []


def test_a_recognized_artwork_enters_the_catalogue(cloud):
    cloud.put("/v1/nodes/rome", json=ROME)
    cloud.delete(f"/mock/artworks/{ARENA}")
    assert len(sync(cloud).json()["artworks"]) == 2
    cloud.put("/mock/recognition", json={"status": "recognized", "artwork_id": ARENA})
    data = {"request_id": "550e8400-e29b-41d4-a716-446655440000", "captured_at": "2026-12-28T10:00:00Z", "mode": "on_site"}
    files = {"image": ("photo.jpg", b"\xff\xd8\xff", "image/jpeg"), "metadata": (None, json.dumps(data), "application/json")}
    assert cloud.post("/v1/recognize", files=files).json()["artwork"]["node_id"] == "rome"
    assert [card["artwork_id"] for card in sync(cloud, version=1).json()["artworks"]].count(ARENA) == 1
