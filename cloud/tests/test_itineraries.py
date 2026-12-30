"""Contract 1.4.0, with fictional users and nodes. Never contact an external service."""

import copy
import hashlib
import json
from concurrent.futures import ThreadPoolExecutor
from unittest.mock import Mock
from urllib.parse import quote
from uuid import uuid4

import pytest
from test_api import RID, B, H, N, S, U, client, expect, fixture, token
from test_nodes import ROMA

from lens import itineraries as routes
from lens import itinerary_seed, jobs, populate, sources
from lens.core import (
    ITINERARIES,
    Memory,
    Problem,
    catalog,
    covers,
    publish,
    register,
    seed,
    snapshot,
    validate,
)
from lens.demo import LocalCatalog
from lens.metrics import summarize
from lens.seed import ROME, ROOT

LIST = "/v1/itineraries"
SYNC = "/v1/nodes/rome/itineraries/sync"
DEFS = populate.MANIFEST["itineraries"]
CHURCH, PAINTINGS, ANCIENT = [r["itinerary_id"] for r in DEFS]
WORK = "wd:Q969377"
NODE = dict(ROMA, **itinerary_seed.ROME_NODE)


def pull(api, version=None, node="rome"):
    return expect(
        api.post(
            SYNC.replace("rome", node),
            headers=N if node == "rome" else token("second"),
            json={"applied_version": version},
        ),
        200,
        "ItinerarySyncResponse",
    )


@pytest.fixture
def ready():
    db = Memory()
    seed(db, ROOT, selection=ROME)
    register(db, "rome", NODE)
    before = catalog(db)
    itinerary_seed.prepare(db)
    assert catalog(db)["versions"] == before["versions"]
    assert snapshot(before, "rome") == snapshot(catalog(db), "rome")
    return db, client(db, None)


def test_empty_auth_errors():
    db = Memory()
    api = client(db, None)
    assert expect(api.get(LIST, headers=U), 200, "ItineraryList") == {"itineraries": []}
    expect(api.get(LIST), 401)
    expect(api.get(LIST + "/" + CHURCH, headers=N), 401)
    expect(api.get(LIST + "/bad", headers=U), 400)
    expect(api.get(LIST + "/" + CHURCH, headers=U), 404)
    for auth, status in [(U, 401), (token("second"), 403), (N, 404)]:
        expect(api.post(SYNC, headers=auth, json={"applied_version": None}), status)
    register(db, "rome", NODE)
    for body in [
        {},
        {"applied_version": -1},
        {"applied_version": False},
        {"applied_version": "1"},
    ]:
        expect(api.post(SYNC, headers=N, json=body), 400)
    assert pull(api) == {
        "node_id": "rome",
        "unchanged": False,
        "itineraries_version": 0,
        "itineraries": [],
    }
    assert pull(api, 0)["unchanged"]
    publish(db, nodes=[dict(catalog(db)["nodes"][0], enabled=False)])
    expect(api.post(SYNC, headers=N, json={"applied_version": 0}), 403)


def test_rome_manifest_and_privacy(ready, capsys):
    db, api = ready
    rows = expect(api.get(LIST, headers=U), 200, "ItineraryList")["itineraries"]
    assert [(r["title"], r["stop_count"], r["artwork_count"]) for r in rows] == [
        ("Chiese romaniche", 3, 3),
        ("I luoghi di Caravaggio", 3, 4),
        ("Roma antica", 5, 5),
    ]
    assert all("stops" not in r and r["area_name"] == "Roma" for r in rows)
    assert len(catalog(db)["items"]) == 27
    assert set(routes.installed(db)) == set(populate.REVIEWED) | {
        "wd:" + q for q in ["Q10285", "Q5786", "Q192784", "Q99309", "Q725404"]
    }
    assert set(populate.REVIEWED) == {
        "wd:" + q
        for q in [
            "Q385910",
            "Q609293",
            "Q1729714",
            "Q969377",
            "Q2338417",
            "Q2713203",
            "Q2610936",
        ]
    }
    assert "description" not in json.dumps(db.get(ITINERARIES))
    for row in rows:
        path = LIST + "/" + row["itinerary_id"]
        full = expect(api.get(path, headers=B), 200, "Itinerary")
        stops = full["stops"]
        assert all(covers(NODE, s["location"]) for s in stops)
        for k in ("lat", "lon"):
            assert full["center"][k] == pytest.approx(
                sum(s["location"][k] for s in stops) / len(stops)
            )
        for stop in stops:
            for a in stop["artworks"]:
                assert not a["references"]
                assert a["location"] and any(
                    "it.wikipedia.org" in x["url"] for x in a["sources"]
                )
    point = {"lat": 41.904321, "lon": 12.478912}
    before = copy.deepcopy(db.data)
    assert (
        api.get(LIST, headers=U, params=point).json()["itineraries"][0]["itinerary_id"]
        == PAINTINGS
    )
    for query in [
        "lat=2",
        "lon=2",
        "lat=91&lon=0",
        "lat=0&lon=-181",
        "lat=nan&lon=1",
        "lat=foo&lon=3",
    ]:
        expect(api.get(LIST + "?" + query, headers=U), 400)
    assert db.data == before
    log = capsys.readouterr().out
    for n in point.values():
        assert str(n) not in log and str(n) not in json.dumps(db.data)


def test_versions_coverage_and_updates(ready):
    db, api = ready
    register(
        db, "other", dict(NODE, center=DEFS[0]["stops"][0]["location"], radius_m=200)
    )
    assert pull(api, node="other")["itineraries"] == []
    first = pull(api)
    assert len(first["itineraries"]) == 3
    assert pull(api) == first
    v = first["itineraries_version"]
    assert pull(api, v) == dict(first, unchanged=True, itineraries=[])
    assert db.get("beats/rome") is None
    church_revision = routes.detail(db, CHURCH)["revision"]
    assert church_revision == 2  # the closer node is now the owner of San Clemente
    original = catalog(db)["items"][WORK]
    publish(db, [dict(original, name="Updated", location=None)], admin=True)
    updated = pull(api, v)
    assert updated["itineraries_version"] > v and not updated["unchanged"]
    full = api.get(LIST + "/" + PAINTINGS, headers=U).json()
    stop = full["stops"][0]
    assert stop["artworks"][0]["name"] == "Updated"
    assert stop["artworks"][0]["location"] == stop["location"]
    assert full["revision"] == 2
    assert pull(api, 0, "other")["unchanged"]
    assert routes.detail(db, CHURCH)["revision"] == church_revision
    assert pull(api, updated["itineraries_version"])["unchanged"]
    assert expect(
        api.post(S, headers=N, json={"applied_version": 1}), 200, "SyncResponse"
    )["unchanged"]
    register(db, "other", NODE)
    assert len(pull(api, 0, "other")["itineraries"]) == 3
    assert not pull(api, updated["itineraries_version"])["unchanged"]  # new owner


def test_hidden_removal_and_restore(ready):
    db, api = ready
    v = pull(api)["itineraries_version"]
    items = catalog(db)["items"]
    publish(db, [dict(items[WORK], verification_status="hidden")], admin=True)
    itinerary_seed.prepare(db)
    single = routes.detail(db, PAINTINGS)["stops"][0]["artworks"]
    assert len(single) == 1 and single[0]["artwork_id"] != WORK
    publish(db, [dict(single[0], verification_status="pending")], admin=True)
    assert len(routes.detail(db, PAINTINGS)["stops"]) == 2
    publish(
        db,
        [
            dict(items[key], verification_status="hidden")
            for key in routes.installed(db)
        ],
        admin=True,
    )
    expect(api.get(LIST + "/" + PAINTINGS, headers=U), 404)
    assert pull(api, v) == {
        "node_id": "rome",
        "itineraries_version": 0,
        "unchanged": False,
        "itineraries": [],
    }
    assert pull(api, 0)["unchanged"]
    publish(db, items.values(), admin=True)
    restored = pull(api, v)
    assert not restored["unchanged"] and restored["itineraries_version"] > v
    assert routes.detail(db, PAINTINGS)["revision"] > 2
    assert db.get("system/gemini") is None


def test_isolated_sync_and_reinstall(ready):
    db, api = ready
    v = pull(api)["itineraries_version"]
    prior = catalog(db)["versions"]
    assert itinerary_seed.prepare(db) == pull(api)["itineraries"]
    assert pull(api, v)["unchanged"]
    changed = copy.deepcopy(DEFS)
    changed[0]["title"] = "Nuovo titolo"
    routes.install(db, changed)
    with ThreadPoolExecutor(4) as pool:
        results = list(pool.map(lambda _: routes.sync(db, "rome", v), range(8)))
    assert all(r["itineraries_version"] == v + 1 for r in results)
    assert catalog(db)["versions"] == prior
    assert routes.detail(db, CHURCH)["revision"] == 2
    routes.install(db, [])
    assert not pull(api, v + 1)["itineraries"]


def test_invalid_manifest_and_list_limit():
    db = Memory()
    with pytest.raises(ValueError):
        itinerary_seed.prepare(db)
    row = DEFS[0]
    stop = row["stops"][0]
    for stops in (
        [],
        [stop] * 2,
        [dict(stop, artwork_ids=[])],
        [dict(stop, artwork_ids=["wd:Q1"] * 2)],
        [dict(stop, artwork_ids=["wd:Q" + str(i) for i in range(1, 7)])],
        [dict(stop, stop_id="bad id")],
    ):
        with pytest.raises((ValueError, Problem)):
            routes.install(db, [dict(row, stops=stops)])
    assert db.get(ITINERARIES) is None
    seed(db, ROOT, selection=ROME)
    routes.install(
        db,
        [dict(DEFS[2], itinerary_id=str(uuid4()), title=f"A{i:02}") for i in range(51)],
    )
    rows = validate("ItineraryList", routes.listing(db, None))["itineraries"]
    assert len(rows) == 50 and rows[-1]["title"] == "A49"


def test_photos_and_persistence(tmp_path, monkeypatch):
    file = tmp_path / "test.db"
    db = LocalCatalog(file)
    seed(db, ROOT, selection=ROME)
    register(db, "rome", NODE)
    register(db, "other", NODE)
    itinerary_seed.prepare(db)
    api = client(db, None)
    v = pull(api)["itineraries_version"]
    assert not routes.detail(db, CHURCH)["image"]
    start = Mock()
    jobs.schedule(db, catalog(db), 20, start)
    start.assert_called_once()

    def images(data, names):
        for name in reversed(names):
            raw = name.encode()
            digest = hashlib.sha256(raw).hexdigest()
            web = {
                "url": "https://example.org/" + digest,
                "source_url": "https://example.org/wiki/File:"
                + quote(name.replace(" ", "_")),
                "author": "test",
                "license": "CC0",
            }
            ref = dict(
                web,
                image_id=digest,
                sha256=digest,
                revision=1,
                asset_path="/v1/assets/" + digest,
            )
            yield ref, web, raw

    fetch = Mock(side_effect=images)
    monkeypatch.setattr(sources, "references", fetch)
    monkeypatch.setattr(sources, "entity", Mock(side_effect=AssertionError))
    report = populate.populate(db, 20)
    assert len(report["rome"]["enriched"]) == 7
    assert fetch.call_count == 7
    db = LocalCatalog(file)
    assert not itinerary_seed.photos(db)
    assert fetch.call_count == 7
    assert len(snapshot(catalog(db), "rome")) == 27
    assert routes.sync(db, "rome", v)["itineraries_version"] > v
    assert routes.detail(db, CHURCH)["image"]
    for key, row in populate.REVIEWED.items():
        a = catalog(db)["items"][key]
        assert [sources.filename(ref) for ref in a["references"]] == row["files"]
        assert a["image"]["source_url"] == a["references"][0]["source_url"]
        assert db.download(a["references"][0]["image_id"]) == row["files"][0].encode()


def test_manual_history_and_metrics(ready):
    db, api = ready
    body = fixture("history_entry_itinerary")
    for mode in ("on_site", "image_only"):
        body["mode"] = mode
        expect(api.put(H + "/" + RID, headers=U, json=dict(body, lat=80)), 204)
        rows = expect(api.get(H, headers=U), 200, "HistoryPage")["items"]
        assert rows == [dict(body, request_id=RID)]
    assert not api.get(H, headers=B).json()["items"]
    for bad in [
        {"origin": "photo"},
        {"itinerary_id": None},
        {"status": "uncertain"},
        {"resolved_by": "edge"},
        {"artwork": dict(body["artwork"], location=None)},
    ]:
        expect(api.put(H + "/" + RID, headers=U, json={**body, **bad}), 400)
    assert not summarize(rows)
    legacy = fixture("history_entry")
    expect(api.put(H + "/" + RID, headers=U, json=legacy), 204)
    assert api.get(H, headers=U).json()["items"] == [dict(legacy, request_id=RID)]
    assert db.get("system/gemini") is None


def test_existing_card_and_partial_photo_retry(ready, monkeypatch):
    db, api = ready
    card = catalog(db)["items"][WORK]
    publish(db, [dict(card, name="Existing", location=None)], admin=True)
    itinerary_seed.prepare(db)
    updated = catalog(db)["items"][WORK]
    assert updated["name"] == "Existing" and updated["location"] == card["location"]
    assert updated["sources"][-1]["url"].endswith("Q638283#P625")
    offline = Mock(side_effect=OSError("Commons offline"))
    monkeypatch.setattr(sources, "references", offline)
    assert set(itinerary_seed.photos(db)) == set(populate.REVIEWED)
    assert len(pull(api)["itineraries"]) == 3
    assert len(snapshot(catalog(db), "rome")) == 20
    assert not db.get("system/gemini")


def test_partial_local_replica_and_independent_version(ready):
    db, api = ready
    # Covers the three churches but not the Borghese Gallery or the Pantheon.
    register(
        db, "other", dict(NODE, center={"lat": 41.885, "lon": 12.488}, radius_m=1200)
    )
    small = pull(api, node="other")
    assert [r["itinerary_id"] for r in small["itineraries"]] == [CHURCH]
    v = pull(api)["itineraries_version"]
    publish(db, [dict(catalog(db)["items"][WORK], description="Edited")], admin=True)
    assert pull(api, small["itineraries_version"], "other")["unchanged"]
    assert not pull(api, v)["unchanged"]
