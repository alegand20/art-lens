"""Opt-in: use only an explicitly configured local emulator and a fictional project."""

import os
from concurrent.futures import ThreadPoolExecutor
from unittest.mock import Mock, patch

import pytest
from test_api import GET, POST, RID, H, N, S, U, client, expect, files, fixture

from lens import jobs
from lens.core import Firestore, Problem, catalog, register, reserve, seed
from lens.seed import ROME, ROOT


def test_local_documents():
    if os.getenv("FIRESTORE_EMULATOR_HOST") != "127.0.0.1:18373":
        pytest.skip("local emulator not requested")
    with patch("google.cloud.storage.Client"):
        db = Firestore("demo-art-lens", "fake-bucket")
    db.put("system/gemini", None)
    db.put("system/catalog", None)
    db.put("users/alice/recognitions/" + RID, None)
    db.upload = lambda *args: None
    seed(db, ROOT, selection=ROME)
    assert len(catalog(db)["items"]) == len(ROME)
    api = client(db, lambda *a: ("unknown", None, None))
    row = fixture("nodes")["nodes"][0]
    assert api.post(S, headers=N, json={"applied_version": None}).status_code == 404
    for _ in range(2):
        expect(
            api.put("/v1/nodes/rome", headers=N, json=dict(row, compute_level=1)), 204
        )
    other = {"Authorization": "Bearer second"}
    expect(
        api.put("/v1/nodes/other", headers=other, json=dict(row, compute_level=2)), 204
    )
    assert (
        api.get("/v1/nodes", params=row["center"], headers=U).json()["nodes"][0][
            "node_id"
        ]
        == "other"
    )
    res = expect(
        api.post(S, headers=N, json={"applied_version": None}), 200, "SyncResponse"
    )
    assert len(res["artworks"]) == len(ROME)
    assert sum(len(a["references"]) for a in res["artworks"]) == sum(
        len(row["files"]) for row in ROME.values()
    )
    other_res = expect(
        api.post("/v1/nodes/other/sync", headers=other, json={"applied_version": None}),
        200,
        "SyncResponse",
    )
    assert res["artworks"] == other_res["artworks"]
    assert res["catalog_version"] == 2
    expect(api.post(POST, files=files(), headers=U), 200, "RecognitionResult")
    assert api.get(GET, headers=U).json()["status"] == "unknown"
    for rid in (RID, "12345678-1234-1234-1234-123456789012"):
        expect(api.put(H + "/" + rid, json=fixture("history_entry"), headers=U), 204)
    page = expect(api.get(H + "?limit=1", headers=U), 200, "HistoryPage")
    second = expect(
        api.get(H, headers=U, params={"cursor": page["next_cursor"]}),
        200,
        "HistoryPage",
    )
    assert len(second["items"]) == 1 and second["items"] != page["items"]

    def attempt(_):
        try:
            return reserve(db, 2)
        except Problem as ex:
            return ex.status

    with ThreadPoolExecutor(4) as pool:
        assert sorted(pool.map(attempt, range(4))) == [1, 2, 429, 429]
        list(
            pool.map(
                lambda i: register(db, f"sg-{i}", fixture("node_registration")),
                range(4),
            )
        )
    saved = catalog(db)
    assert len(saved["nodes"]) == 6 and saved["versions"]["rome"] == 2
    assert all(saved["versions"][f"sg-{i}"] == 0 for i in range(4))

    # Separate Firestore clients simulate several service instances sharing the same job.
    db.put(jobs.STATE, None)
    with patch("google.cloud.storage.Client"):
        other_instance = Firestore("demo-art-lens", "fake-bucket")
    start = Mock()
    with ThreadPoolExecutor(4) as pool:
        list(
            pool.map(
                lambda client: jobs.schedule(client, saved, 20, start),
                [db, other_instance] * 2,
            )
        )
    start.assert_called_once_with()
    jobs.run_job(other_instance, 20, lambda *_: {})
    jobs.schedule(db, saved, 20, start)
    start.assert_called_once_with()


def test_emulated_geolocation_update():
    if os.getenv("FIRESTORE_EMULATOR_HOST") != "127.0.0.1:18373":
        pytest.skip("local emulator not requested")
    from lens.core import publish, sync_response

    with patch("google.cloud.storage.Client"):
        db = Firestore("demo-art-lens-geo", "fake-bucket")
    db.put("system/catalog", None)
    art = fixture("sync_changed")["artworks"][0]
    row = fixture("nodes")["nodes"][0]
    register(db, "rome", dict(row, compute_level=1))
    publish(db, [dict(art, location=None, node_id=None)])
    saved = catalog(db)
    assert saved["items"][art["artwork_id"]]["location"] is None
    assert sync_response(saved, "rome", 0)["unchanged"]
    publish(db, [art], locate=True)
    updated = catalog(db)
    sync = sync_response(updated, "rome", 0)
    assert sync["catalog_version"] == 1 and sync["artworks"][0]["revision"] == 2
    publish(db, [dict(art, location={"lat": 1, "lon": 1})], locate=True)
    assert catalog(db) == updated


def test_itineraries_across_local_instances():
    if os.getenv("FIRESTORE_EMULATOR_HOST") != "127.0.0.1:18373":
        pytest.skip("local emulator not requested")
    from test_itineraries import NODE, PAINTINGS, WORK, pull

    from lens import itineraries, itinerary_seed
    from lens.core import ITINERARIES, publish

    with patch("google.cloud.storage.Client"):
        db = Firestore("demo-art-lens", "fake-bucket")
        replica = Firestore("demo-art-lens", "fake-bucket")
    db.put(ITINERARIES, None)
    db.put("system/catalog", None)
    seed(db, ROOT, selection=ROME)
    register(db, "rome", NODE)
    register(db, "rome-mac", NODE)
    itinerary_seed.prepare(db)
    api = client(replica, None)
    first = pull(api)
    assert len(first["itineraries"]) == 3
    assert pull(api, first["itineraries_version"])["unchanged"]
    item = catalog(db)["items"][WORK]
    publish(db, [dict(item, name="Correction")], admin=True)
    with ThreadPoolExecutor(2) as pool:
        results = list(
            pool.map(
                lambda instance: itineraries.sync(instance, "rome", 1), [db, replica]
            )
        )
    assert results[0] == results[1]
    assert results[0]["itineraries_version"] == 2
    assert itineraries.sync(db, "rome-mac", None)["itineraries_version"] == 1
    assert itineraries.detail(replica, PAINTINGS)["revision"] == 2
    body = fixture("history_entry_itinerary")
    expect(api.put(H + "/" + RID, headers=U, json=body), 204)
    assert db.get("users/alice/history/" + RID)["itinerary_id"] == body["itinerary_id"]
    db.put(ITINERARIES, None)
