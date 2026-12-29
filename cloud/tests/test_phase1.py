"""Cloud-only registration, population and logging checks. No external I/O."""

import hashlib
import json
from concurrent.futures import ThreadPoolExecutor
from unittest.mock import Mock, patch

import google.auth
import pytest
from fastapi.testclient import TestClient
from google.auth.credentials import AnonymousCredentials
from google.auth.transport.requests import AuthorizedSession
from test_api import META, POST, RID, U, files
from test_nodes import ROMA, SG, artwork, headers, put, sync

from lens import jobs, populate, runtime, sources
from lens.api import create
from lens.core import Memory, catalog, publish, register, seed
from lens.seed import ROME, ROOT

JOB = "projects/demo/locations/europe-west1/jobs/art-lens-populate"


def cloud(store, start):
    def schedule(cat):
        jobs.schedule(store, cat, 1, start)

    return TestClient(
        create(
            store,
            {"alice": "alice"}.get,
            {
                k: hashlib.sha256(("demo-" + k).encode()).hexdigest()
                for k in ("rome", "other")
            },
            lambda *args: ("unknown", None, None),
            schedule=schedule,
        )
    )


def test_english_seed_and_complete_zones_do_not_start_jobs():
    store = Memory()
    cat = seed(store, ROOT, selection=ROME)
    assert len(cat["items"]) == 20 and len(store.assets) == 60
    assert all(
        a["name"] == ROME[k[3:]]["name"]
        and a["name"][0].isupper()
        and a["description"] == ROME[k[3:]]["description"]
        and len(a["references"]) == 3
        for k, a in cat["items"].items()
    )
    assert "amphitheatre" in cat["items"]["wd:Q10285"]["description"]
    cat = register(store, "rome", ROMA)
    assert jobs.work(cat, 20) == []
    assert jobs.work(cat, 21)
    assert not jobs.work(dict(cat, nodes=[dict(cat["nodes"][0], enabled=False)]), 21)


def test_card_uses_english_but_keeps_local_name(monkeypatch):
    def values(data, prop):
        return [{"latitude": 41.9, "longitude": 12.5, "globe": "example.org/Q2"}]

    monkeypatch.setattr(sources, "values", values)
    data = {
        "id": "Q1",
        "labels": {"it": {"value": "Roma"}},
        "descriptions": {"it": {"value": "esempio"}, "en": {"value": "example"}},
        "sitelinks": {"itwiki": {"title": "Roma"}},
    }
    card = sources.card(data, "monument")
    assert card["name"] == "Roma" and card["description"] == "example"
    assert card["artwork_id"] == "wd:Q1"


def views(count):
    original = artwork()
    for i in range(count):
        raw = f"test{i}".encode()
        digest = hashlib.sha256(raw).hexdigest()
        ref = dict(
            original["references"][0],
            sha256=digest,
            image_id=digest,
            source_url=f"https://example.org/wiki/File:view{i}.jpg",
            asset_path="/v1/assets/" + digest,
        )
        yield ref, original["image"], raw


def test_registration_to_worker_to_replication(monkeypatch, capsys):
    store = Memory()
    start = Mock()
    api = cloud(store, start)
    put(api, "rome", ROMA)
    put(api, "other", dict(ROMA, compute_level=2))
    assert sync(api, "rome")["catalog_version"] == 0
    start.assert_called_once_with()
    ranked = Mock(return_value=[(20, "Q10285", "monument")])
    monkeypatch.setattr(populate, "ranked", ranked)
    monkeypatch.setattr(sources, "entity", lambda qid: {"id": qid})
    monkeypatch.setattr(sources, "precise_location", lambda data: True)
    monkeypatch.setattr(sources, "card", lambda *a: dict(artwork(), references=[]))
    monkeypatch.setattr(populate, "pictures", lambda data: ["a", "b", "c", "d"])
    refs = list(views(4))
    # A renamed duplicate and a second JPEG from the same source must be skipped.
    alias = dict(refs[3][0], source_url=refs[0][0]["source_url"])
    monkeypatch.setattr(
        sources,
        "references",
        lambda *a, **kw: iter([refs[0], refs[0], (alias, *refs[3][1:]), *refs[1:3]]),
    )
    report = jobs.run_job(store, 1, populate.populate)
    assert report["rome"]["missing"] == 0
    ranked.assert_called_once()
    a = sync(api, "rome", 0)
    assert a["artworks"] == sync(api, "other", 0)["artworks"]
    assert len(a["artworks"][0]["references"]) == len(store.assets) == 3
    assert sync(api, "rome", 1)["unchanged"]
    start.assert_called_once_with()
    assert (
        api.post(
            POST, files=files(dict(META, ocr_text="PRIVATE_OCR")), headers=U
        ).status_code
        == 200
    )
    assert (
        api.post(
            "/v1/nodes/rome/sync", headers=headers("other"), json={"applied_version": 0}
        ).status_code
        == 403
    )
    logs = capsys.readouterr().out
    for secret in (
        "PRIVATE_OCR",
        "demo-rome",
        "demo-other",
        "alice",
        "location",
        "example.org",
    ):
        assert secret not in logs
    requests = [
        json.loads(line)
        for line in logs.splitlines()
        if json.loads(line).get("event") == "api_request"
    ]
    assert any(
        r["operation"] == "sync" and r.get("sent_artworks") == 1 for r in requests
    )
    assert any(r.get("request_id") == RID and r["status"] == 200 for r in requests)
    assert any(r["status"] == 403 for r in requests)
    assert all(r["duration_ms"] >= 0 for r in requests)


def test_one_launch_per_area_and_bounded_dispatch_retries(capsys, monkeypatch):
    store = Memory()
    start = Mock(side_effect=TimeoutError("secret"))
    api = cloud(store, start)
    now = [1000]
    monkeypatch.setattr(jobs.time, "time", lambda: now[0])
    put(api, "rome", ROMA)
    for _ in range(3):
        sync(api, "rome")
        now[0] += jobs.START_WINDOW + 1
    assert start.call_count == 2
    put(api, "rome", SG)
    assert start.call_count == 3
    logs = capsys.readouterr().out
    assert "population_start_failed" in logs and "secret" not in logs


def test_job_lease_survives_concurrency_and_new_areas():
    store = Memory()
    cat = register(store, "rome", ROMA)
    start = Mock()
    with ThreadPoolExecutor(6) as pool:
        list(pool.map(lambda _: jobs.schedule(store, cat, 1, start), range(12)))
    start.assert_called_once_with()

    def worker(db, minimum):
        register(db, "rome-2", ROMA)
        register(db, "singapore", SG)
        jobs.schedule(db, catalog(db), minimum, start)
        jobs.run_job(db, minimum, lambda *_: pytest.fail("concurrent job"))
        start.assert_called_once_with()
        return {}

    jobs.run_job(store, 1, worker)
    jobs.schedule(store, catalog(store), 1, start)
    assert start.call_count == 2
    jobs.run_job(store, 1, lambda *_: {})
    jobs.schedule(store, catalog(store), 1, start)
    assert start.call_count == 2
    publish(store, [artwork()])
    jobs.schedule(store, catalog(store), 1, start)
    assert start.call_count == 3  # new sparse discovery


def test_one_failed_worker_can_recover():
    store = Memory()
    cat = register(store, "rome", ROMA)
    start = Mock()
    jobs.schedule(store, cat, 1, start)
    with pytest.raises(OSError):
        jobs.run_job(store, 1, Mock(side_effect=OSError()))
    jobs.schedule(store, cat, 1, start)
    assert start.call_count == 1
    store.put(jobs.STATE, dict(store.get(jobs.STATE), until=0))
    jobs.schedule(store, cat, 1, start)
    assert start.call_count == 2
    jobs.run_job(store, 1, lambda *_: {})
    assert "running" not in store.get(jobs.STATE)


def test_same_area_searched_once_even_if_no_candidates(monkeypatch):
    store = Memory()
    for key in ["rome", "other"]:
        register(store, key, ROMA)
    ranked = Mock(return_value=[])
    monkeypatch.setattr(populate, "ranked", ranked)
    report = populate.populate(store, 20)
    ranked.assert_called_once()
    assert all(r["missing"] == 20 for r in report.values())


def test_existing_original_not_downloaded_again(monkeypatch):
    existing = list(views(1))[0][0]
    monkeypatch.setattr(populate, "pictures", lambda data: ["view0.jpg", "view1.jpg"])
    images = Mock(return_value=iter([]))
    monkeypatch.setattr(sources, "references", images)
    assert not list(populate.extra_views({}, [existing], set()))
    images.assert_called_once_with({}, names=["view1.jpg"])


def test_runtime_only_triggers_configured_job(monkeypatch):
    db = Memory()
    monkeypatch.setattr(runtime, "backend", lambda: db)
    for var in [
        "FIRESTORE_EMULATOR_HOST",
        "FIREBASE_AUTH_EMULATOR_HOST",
        "STORAGE_EMULATOR_HOST",
    ]:
        monkeypatch.delenv(var, raising=False)
    monkeypatch.setenv(
        "NODE_HASHES", json.dumps({"rome": hashlib.sha256(b"demo-rome").hexdigest()})
    )
    monkeypatch.setenv("POPULATION_JOB", JOB)
    monkeypatch.setenv("MIN_ARTWORKS", "1")
    monkeypatch.setattr(
        google.auth, "default", lambda **kw: (AnonymousCredentials(), None)
    )
    with (
        patch("firebase_admin.initialize_app"),
        patch.object(AuthorizedSession, "post") as post,
    ):
        post.return_value.json.return_value = {"name": "operations/test"}
        c = TestClient(runtime.production())
        assert c.put("/v1/nodes/rome", headers=U, json=ROMA).status_code == 401
        post.assert_not_called()
        put(c, "rome", dict(ROMA, job="not-trusted"))
        post.assert_called_once_with(
            "https://run.googleapis.com/v2/" + JOB + ":run",
            json={},
            timeout=(2, 3),
            allow_redirects=False,
        )
        sync(c, "rome")
        post.assert_called_once()


def test_two_views_not_enough_for_bulk_publication(monkeypatch):
    monkeypatch.setattr(sources, "entity", lambda qid: {"id": qid})
    monkeypatch.setattr(sources, "precise_location", lambda data: True)
    monkeypatch.setattr(sources, "card", lambda *a: dict(artwork(), references=[]))
    monkeypatch.setattr(populate, "pictures", lambda data: ["a", "b"])
    monkeypatch.setattr(sources, "references", lambda *a, **kw: views(2))
    assert populate.make_card(ROMA, "Q10285", "monument") is None


def test_cached_name_is_updated_without_downloading_photos(tmp_path, monkeypatch):
    from lens import seed as seed_module

    qid = "Q725404"
    row = ROME[qid]
    item = json.loads((ROOT / f"{qid}.json").read_text())
    item["name"] = "piramide Cestia"
    for source in item["sources"]:
        source["title"] = source["title"].replace("Piramide Cestia", item["name"])
    (tmp_path / f"{qid}.json").write_text(json.dumps(item))
    with pytest.raises(ValueError, match="Stale seed names"):
        seed(Memory(), tmp_path, selection={qid: row})
    for ref in item["references"]:
        path = ROOT / (ref["image_id"] + ".jpg")
        (tmp_path / path.name).write_bytes(path.read_bytes())
    monkeypatch.setattr(seed_module, "ROOT", tmp_path)
    monkeypatch.setattr(seed_module, "references", Mock(side_effect=AssertionError))
    updated = seed_module.prepare(qid, row)
    assert updated["name"] == "Piramide Cestia"
    assert all(s["title"].endswith(updated["name"]) for s in updated["sources"])
    assert updated["references"] == item["references"]
    assert seed_module.prepare(qid, row) == updated


def test_stale_catalog_requires_local_regeneration(tmp_path):
    a = artwork()
    (tmp_path / "Q10285.json").write_text(json.dumps(a))
    with pytest.raises(ValueError, match="Stale seed descriptions"):
        seed(Memory(), tmp_path, selection=ROME)
