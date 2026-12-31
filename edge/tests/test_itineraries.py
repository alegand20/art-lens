"""Itineraries received from the cloud and kept on disk, against the mock cloud on a real port."""

import json
import sqlite3
from contextlib import closing

import pytest
from contract import check_schema
from fake_model import fake_models
from fastapi.testclient import TestClient
from mock_server import wait_until
from test_sync import ARENA, FOUNTAIN, ROME, TEMPLE, Node, anyio_backend, events, mock, node, server  # noqa: F401

from artlens_edge.api.app import create_app
from artlens_edge.config import load_settings
from artlens_edge.itineraries.store import ItineraryStore
from artlens_edge.logs import setup_logs

pytestmark = pytest.mark.anyio

MONUMENTS, PAINTINGS = "Sample monuments", "Sample paintings"


def state(node) -> tuple[int | None, list[str]]:
    current = node.itineraries.current
    return current.version, [itinerary.title for itinerary in current.items]


async def test_a_new_node_receives_the_itineraries_of_its_area(node, mock):
    assert state(node) == (None, [])
    await node.sync()
    assert mock.nodes["rome"].applied_itineraries_version is None
    assert state(node) == (1, [MONUMENTS, PAINTINGS])
    # The museum has artworks that the node cannot recognize: they do not enter its catalogue.
    assert node.artworks == ROME
    assert len(node.itineraries.current.items[1].stops[0].artworks) == 3


async def test_the_itineraries_are_not_changed_on_the_way(node, mock):
    mock.itineraries[0]["note"] = {"text": "Optional detail, unknown to the edge"}
    mock.artworks[ARENA]["period"] = {"from": 70, "to": 80}
    await node.sync()
    await node.restart()
    received = [json.loads(itinerary.model_dump_json()) for itinerary in node.itineraries.current.items]
    assert received == mock.nodes["rome"].itineraries
    assert received[0]["stops"][0]["artworks"][0]["period"] == {"from": 70, "to": 80}
    for itinerary in received:
        check_schema("Itinerary", itinerary)


@pytest.mark.parametrize(
    ("radius_m", "expected"),
    [("10000", (1, [MONUMENTS, PAINTINGS])), ("1450", (1, [PAINTINGS])), ("500", (0, []))],
)
async def test_every_stop_must_be_in_the_area(env, server, radius_m, expected):
    node = Node(env | {"CLOUD_URL": server.url, "NODE_RADIUS_M": radius_m})
    await node.restart()
    await node.sync()
    assert state(node) == expected
    await node.stop()


async def test_unchanged_deletes_nothing(node, mock):
    await node.sync()
    before = node.itineraries.current
    await node.sync()
    assert mock.nodes["rome"].applied_itineraries_version == 1
    assert node.itineraries.current is before


async def test_a_removed_itinerary_disappears(node, mock):
    await node.sync()
    mock.itineraries.pop(0)
    await node.sync()
    assert state(node) == (2, [PAINTINGS])
    await node.restart()
    assert state(node) == (2, [PAINTINGS])
    mock.itineraries.clear()
    await node.sync()
    await node.restart()
    assert state(node) == (3, [])


async def test_a_changed_or_hidden_artwork_arrives_also_in_the_itineraries(node, mock):
    await node.sync()
    mock.artworks[ARENA]["description"] = "New description"
    mock.hidden.add(FOUNTAIN)
    await node.sync()
    monuments, paintings = node.itineraries.current.items
    assert [stop.artworks[0].artwork_id for stop in monuments.stops] == [ARENA, TEMPLE]
    assert monuments.stops[0].artworks[0].description == "New description"
    assert len(paintings.stops) == 1


def stops(change):
    """Change the stops of the first itinerary."""

    def apply(answer):
        change(answer["itineraries"][0]["stops"])

    return apply


def first_card(**changes):
    return stops(lambda stops: stops[0]["artworks"][0].update(changes))


def copies(items: list[dict], number: int, name: str) -> list[dict]:
    return [items[0] | {name: f"art:{n:08d}-0000-4000-8000-000000000000"} for n in range(number)]


@pytest.mark.parametrize(
    ("change", "reason"),
    [
        (lambda answer: answer.update(node_id="paris"), "for another node"),
        (lambda answer: answer.update(unchanged=True, itineraries=[]), "says `unchanged`"),
        (lambda answer: answer.update(itineraries_version=-1), "itineraries_version"),
        (lambda answer: answer["itineraries"].append(answer["itineraries"][0]), "same itinerary_id"),
        (lambda answer: answer["itineraries"][0].update(itinerary_id="monuments"), "itinerary_id"),
        (lambda answer: answer["itineraries"][0].update(title=""), "title"),
        (lambda answer: answer["itineraries"][0].pop("image"), "image"),
        (stops(lambda stops: stops.clear()), "stops"),
        (stops(lambda stops: stops.extend(copies(stops, 9, "stop_id"))), "stops"),
        (stops(lambda stops: stops[1].update(stop_id=stops[0]["stop_id"])), "same stop_id"),
        (stops(lambda stops: stops[1].update(artworks=stops[0]["artworks"])), "same artwork_id"),
        (stops(lambda stops: stops[0].update(location=None)), "location"),
        (stops(lambda stops: stops[0].update(artworks=[])), "artworks"),
        (stops(lambda stops: stops[0].update(artworks=copies(stops[0]["artworks"], 6, "artwork_id"))), "artworks"),
        (first_card(location=None), "location"),
        (first_card(verification_status="pending"), "verification_status"),
        (first_card(artwork_id="arena"), "artwork_id"),
        (first_card(references=[{}]), "references"),
    ],
)
async def test_an_invalid_answer_is_refused_and_the_artworks_go_on(node, mock, monkeypatch, capsys, change, reason):
    await node.sync()
    before = node.itineraries.current
    original = type(mock).sync_itineraries

    def altered(self, node_id, applied_version):
        answer = original(self, node_id, None) | {"itineraries_version": 9}
        answer = json.loads(json.dumps(answer))
        change(answer)
        return answer

    monkeypatch.setattr(type(mock), "sync_itineraries", altered)
    mock.hidden.add(TEMPLE)
    setup_logs("rome", "INFO")
    await node.sync()
    assert node.itineraries.current is before
    assert (node.version, node.artworks) == (2, [ARENA, FOUNTAIN])
    problems = [line for line in events(capsys) if line["event"] == "itineraries_sync_failed"]
    assert len(problems) == 1
    assert reason in problems[0]["reason"] and problems[0]["level"] == "WARNING"

    monkeypatch.undo()
    await node.sync()
    assert state(node)[0] == 2


@pytest.mark.parametrize(
    ("fault", "reason"),
    [
        # The cloud of version 1.3.1.
        ({"itineraries_status": 404}, "the cloud does not have the itineraries yet"),
        ({"itineraries_status": 503}, "the cloud answered 503"),
        ({"invalid_itinerary": True}, "invalid itineraries"),
    ],
)
async def test_a_problem_of_the_cloud_changes_nothing_and_is_logged_once(node, mock, capsys, fault, reason):
    setup_logs("rome", "INFO")
    await node.sync()
    before = node.itineraries.current
    mock.faults = type(mock.faults)(**fault)
    mock.hidden.add(TEMPLE)
    for _ in range(3):
        await node.sync()
    assert node.itineraries.current is before
    assert node.artworks == [ARENA, FOUNTAIN]
    mock.faults = type(mock.faults)()
    await node.sync()
    assert state(node)[0] == 2
    lines = events(capsys)
    names = [line["event"] for line in lines if "itineraries" in line["event"]]
    assert names == [
        "itineraries_applied", "itineraries_sync_failed", "itineraries_applied", "itineraries_sync_recovered",
    ]  # fmt: skip
    assert reason in next(line for line in lines if line["event"] == "itineraries_sync_failed")["reason"]
    # A 404 here does not make the node register again.
    assert [line["event"] for line in lines].count("node_registered") == 1


async def test_restart_without_cloud_uses_the_local_itineraries(node, server):
    await node.sync()
    before = node.itineraries.current
    server.stop()
    await node.restart()
    assert node.itineraries.current == before
    server.start()


@pytest.mark.parametrize("change", [{"NODE_ID": "paris"}, {"CLOUD_URL": "https://other.example.org"}])
async def test_the_itineraries_of_another_node_or_cloud_are_not_used(node, env, change):
    await node.sync()
    other = Node(env | {"CLOUD_URL": node.settings.cloud_url} | change)
    await other.restart()
    assert state(other) == (None, [])
    await other.stop()


async def test_a_forgotten_node_asks_for_all_the_itineraries(node, mock):
    await node.sync()
    # The cloud restarts from zero with other itineraries: its version 1 is not the one of the node.
    mock.nodes.clear()
    mock.itineraries.pop(0)
    await node.sync()
    assert mock.nodes["rome"].applied_itineraries_version is None
    assert state(node) == (1, [PAINTINGS])


async def test_the_data_of_a_node_without_itineraries_stay_valid(node, mock):
    await node.sync()
    with closing(sqlite3.connect(node.settings.data_dir / "catalog.db")) as db, db:
        db.execute("DROP TABLE itineraries")  # As in version 1.0.
    mock.sent_images.clear()
    await node.restart()
    assert (node.version, node.artworks, node.calls) == (1, ROME, (6, 6))
    assert state(node) == (None, [])
    await node.sync()
    assert state(node) == (1, [MONUMENTS, PAINTINGS])
    assert (mock.sent_images, node.calls) == ([], (6, 6))


async def test_saved_itineraries_that_cannot_be_read_are_asked_again(node):
    await node.sync()
    with closing(sqlite3.connect(node.settings.data_dir / "catalog.db")) as db, db:
        db.execute("""UPDATE itineraries SET itineraries = '[{"title": "old format"}]'""")
    await node.restart()
    assert (state(node), node.artworks) == ((None, []), ROME)
    await node.sync()
    assert state(node) == (1, [MONUMENTS, PAINTINGS])


async def test_a_problem_of_the_disk_does_not_stop_the_artworks(node, mock, monkeypatch, capsys):
    await node.sync()
    before = node.itineraries.current

    def full_disk(*_):
        raise OSError("no space left")

    monkeypatch.setattr(ItineraryStore, "replace", full_disk)
    mock.hidden.add(TEMPLE)
    setup_logs("rome", "INFO")
    await node.sync()
    assert node.itineraries.current is before
    assert node.artworks == [ARENA, FOUNTAIN]
    problem = next(line for line in events(capsys) if line["event"] == "itineraries_sync_failed")
    assert (problem["level"], problem["reason"]) == ("ERROR", "OSError")
    assert "no space left" in problem["traceback"]
    monkeypatch.undo()
    await node.sync()
    assert state(node)[0] == 2


def test_the_service_receives_them_when_the_cloud_is_updated(env, server):
    server.cloud.faults.itineraries_status = 404
    app = create_app(load_settings(env | {"CLOUD_URL": server.url, "SYNC_INTERVAL_S": "0.05"}), fake_models())
    with TestClient(app):
        wait_until(lambda: app.state.node.catalog.current.version == 1)
        assert app.state.node.itineraries.current.version is None
        server.cloud.faults.itineraries_status = None
        wait_until(lambda: app.state.node.itineraries.current.version == 1)
