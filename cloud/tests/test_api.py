import hashlib
import io
import json
import threading
from concurrent.futures import ThreadPoolExecutor
from uuid import uuid4

import pytest
from fastapi.testclient import TestClient
from PIL import Image

from lens import sources
from lens.api import create
from lens.core import (
    SPEC,
    Memory,
    Problem,
    catalog,
    owner,
    publish,
    reserve,
    snapshot,
    validate,
)
from lens.demo import fixture
from lens.gemini import Gemini


def token(s):
    return {"Authorization": "Bearer " + s}


U = token("alice")
B = token("bob")
N = token("edge")
S = "/v1/nodes/rome/sync"
H = "/v1/history"
POST = "/v1/recognize"
META = fixture("recognize_metadata_on_site")
RID = META["request_id"]
GET = "/v1/recognitions/" + RID
buf = io.BytesIO()
Image.new("RGB", (32, 32), "red").save(buf, "JPEG")
PHOTO = buf.getvalue()


def files(meta=META, image=PHOTO, filename=None):
    return {
        "image": ("image.jpg", image, "image/jpeg"),
        "metadata": (filename, json.dumps(meta), "application/json"),
    }


def expect(r, code=200, schema=None):
    assert r.status_code == code, (
        r.text[:200]
        if not r.headers.get("content-type", "").startswith("image")
        else "image"
    )
    if schema or code >= 400:
        return validate(schema or "Error", r.json())


def client(db, engine):
    return TestClient(
        create(
            db,
            {"alice": "alice", "bob": "bob"}.get,
            {
                k: hashlib.sha256(v.encode()).hexdigest()
                for k, v in [("rome", "edge"), ("other", "second")]
            },
            engine,
        )
    )


@pytest.fixture
def db():
    db = Memory()
    rows = fixture("nodes")["nodes"]
    rows.append(dict(rows[0], node_id="other", center={"lat": 0, "lon": 1}))
    art = fixture("sync_changed")["artworks"][0]
    ref = art["references"][0]
    ref["sha256"] = hashlib.sha256(PHOTO).hexdigest()
    db.upload(ref["image_id"], PHOTO)
    publish(db, [art], rows)
    return db


@pytest.fixture
def api(db):
    return client(db, lambda *args: ("unknown", None, None))


def test_contract_routes_and_auth(api):
    expected = {
        (path, m.upper())
        for path, ops in SPEC["paths"].items()
        for m, s in ops.items()
        if isinstance(s, dict) and "cloud" in s.get("tags", [])
    }
    assert expected == {(r.path, m) for r in api.app.routes for m in r.methods}
    expect(api.get("/v1/health"), 200, "Health")
    expect(api.get("/v1/nodes", headers=N), 401)
    expect(api.get(H), 401)
    expect(api.post(S, headers=U, json={"applied_version": None}), 401)
    expect(api.post(S, headers=token("second"), json={"applied_version": None}), 403)


def test_sync_and_removal(api, db):
    def sync(v):
        return expect(
            api.post(S, headers=N, json={"applied_version": v}), 200, "SyncResponse"
        )

    x = sync(None)
    assert len(x["artworks"]) == 1
    ref = x["artworks"][0]["references"][0]
    assert (
        hashlib.sha256(api.get(ref["asset_path"], headers=N).content).hexdigest()
        == ref["sha256"]
    )
    expect(api.get(ref["asset_path"], headers=U), 401)
    expect(api.get(ref["asset_path"], headers=token("second")), 403)
    assert sync(1)["unchanged"]
    assert expect(api.get("/v1/nodes", headers=U), 200, "NodeList")["nodes"][0][
        "last_seen"
    ]
    publish(db, [dict(x["artworks"][0], verification_status="hidden")], admin=True)
    assert sync(1) == dict(
        node_id="rome", catalog_version=2, unchanged=False, artworks=[]
    )
    expect(api.get(ref["asset_path"], headers=N), 404)
    expect(api.post(S, headers=N, json={}), 400)


def test_geography(db):
    n = catalog(db)["nodes"][0]
    assert owner(n["center"], [n, dict(n, node_id="a")]) == "a"
    assert owner(None, [n]) is None
    assert owner({"lat": 0, "lon": 1}, [n]) is None


def test_history(api):
    body = fixture("history_entry")
    body["artwork"]["photo"] = "not stored"
    body["location"] = {"lat": 1, "lon": 2}
    for rid in (RID, RID, str(uuid4())):
        expect(api.put(H + "/" + rid, json=body, headers=U), 204)
    page = expect(api.get(H + "?limit=1", headers=U), 200, "HistoryPage")
    assert (
        page["next_cursor"]
        and "photo" not in page["items"][0]["artwork"]
        and "location" not in page["items"][0]
    )
    next_page = expect(
        api.get(H, headers=U, params=dict(cursor=page["next_cursor"])),
        200,
        "HistoryPage",
    )
    assert (
        next_page["next_cursor"] is None
        and len(next_page["items"]) == 1
        and next_page["items"] != page["items"]
    )
    assert api.get(H, headers=B).json()["items"] == []
    expect(api.put(H + "/" + RID, json=dict(body, status="unknown"), headers=U), 400)
    expect(api.get(H + "?cursor=abc", headers=U), 400)
    expect(api.get(H + "?limit=0", headers=U), 400)
    for _ in range(2):
        expect(api.delete(H + "/" + RID, headers=U), 204)
    assert len(api.get(H, headers=U).json()["items"]) == 1


@pytest.mark.parametrize(
    "data",
    [
        {},
        dict(META, heading_deg=360),
        dict(META, captured_at="2026-01-01"),
        dict(META, location={"lat": 91, "lon": 20}),
        dict(META, excluded_ids=["Q5"]),
    ],
)
def test_bad_request(api, data):
    assert (
        expect(api.post(POST, files=files(data), headers=U), 400)["error"]["code"]
        == "invalid_request"
    )


def test_bytes(api):
    expect(api.post(POST, files=files(image=b"garbage"), headers=U), 400)
    assert (
        expect(api.post(POST, files=files(image=b"x" * 5000001), headers=U), 413)[
            "error"
        ]["code"]
        == "image_too_large"
    )
    expect(
        api.post(POST, files=files(filename="m.json"), headers=U),
        200,
        "RecognitionResult",
    )
    expect(api.get(GET, headers=B), 404)


def test_single_flight(db):
    running = threading.Event()
    release = threading.Event()
    calls = []

    def engine(*args):
        calls.append(True)
        running.set()
        release.wait(5)
        return "unknown", None, "test"

    api = client(db, engine)

    def post():
        return api.post(POST, files=files(), headers=U)

    with ThreadPoolExecutor() as pool:
        future = pool.submit(post)
        assert running.wait(3)
        try:
            active = expect(post(), 202, "RecognitionResult")
            assert active == expect(api.get(GET, headers=U), 200, "RecognitionResult")
        finally:
            release.set()
        result = expect(future.result(), 200, "RecognitionResult")
    assert post().json() == result and len(calls) == 1
    assert not api.get(H, headers=U).json()["items"]
    expect(api.post(POST, files=files(), headers=B), 200)
    assert len(calls) == 2


def test_retry(db):
    db.put("users/alice/recognitions/" + RID, {"until": 1})
    api = client(db, Gemini("demo", 0))
    expect(api.get(GET, headers=U), 503)
    expect(api.post(POST, headers=U, files=files()), 503)
    expect(
        client(db, lambda *a: ("unknown", None, None)).post(
            POST, headers=U, files=files()
        ),
        200,
    )
    assert reserve(db, 1) == 1
    with pytest.raises(Problem):
        reserve(db, 1)


@pytest.mark.parametrize(
    ("scenario", "expected"),
    [
        ("yes", "recognized"),
        ("three_views", "recognized"),
        ("mismatch", "uncertain"),
        ("absent", "unknown"),
        ("excluded", "unknown"),
        ("no_ref", "uncertain"),
        ("no_source", "uncertain"),
        ("upload_fail", "recognized"),
    ],
)
def test_discovery(db, monkeypatch, scenario, expected):
    model = Gemini("demo", 2)
    new = fixture("sync_changed")["artworks"][0]
    new.update(
        name="Discovery",
        artwork_id="wd:Q4567",
        references=[],
        sources=[{"url": "https://www.wikidata.org/wiki/Q4567", "title": "Test"}],
    )
    other_photo = PHOTO + b"second"
    ref = fixture("sync_changed")["artworks"][0]["references"][0]
    ref.update(
        image_id="new",
        asset_path="/v1/assets/new",
        sha256=hashlib.sha256(other_photo).hexdigest(),
    )
    monkeypatch.setattr(
        sources, "identity", lambda name: None if scenario == "no_source" else "Q4567"
    )
    monkeypatch.setattr(sources, "entity", lambda qid: {"id": qid})
    monkeypatch.setattr(sources, "card", lambda *a: new)
    views = [] if scenario == "no_ref" else [(ref, new["image"], other_photo)]
    if scenario == "three_views":
        for tag in ("new", "extra", "last", "fourth"):
            photo = other_photo if tag == "new" else other_photo + tag.encode()
            extra = dict(
                ref,
                image_id=tag,
                sha256=hashlib.sha256(photo).hexdigest(),
                asset_path="/v1/assets/" + tag,
                source_url="https://example.org/" + tag,
            )
            views.append((extra, new["image"], photo))
    monkeypatch.setattr(sources, "references", lambda data: iter(views))
    monkeypatch.setattr(
        sources,
        "nearby",
        lambda point: [] if point is None else pytest.fail("GPS leaked"),
    )
    if scenario == "upload_fail":
        monkeypatch.setattr(db, "upload", lambda *args: 1 / 0)
    answers = iter(
        [
            dict(
                name="" if scenario == "absent" else "Discovery",
                kind="monument",
                clear=True,
            ),
            dict(same=scenario != "mismatch", distinctive_features="details"),
        ]
    )
    monkeypatch.setattr(model, "ask", lambda *a: next(answers))
    meta = dict(
        META,
        mode="image_only",
        excluded_ids=["wd:Q4567"] if scenario == "excluded" else [],
    )
    r = expect(
        client(db, model).post(POST, files=files(meta), headers=U),
        200,
        "RecognitionResult",
    )
    assert r["status"] == expected
    assert len(snapshot(catalog(db), "rome")) == (
        2 if scenario in ("yes", "three_views") else 1
    )
    if scenario == "three_views":
        refs = catalog(db)["items"]["wd:Q4567"]["references"]
        assert [ref["image_id"] for ref in refs] == ["new", "extra", "last"]
        assert r["artwork"]["references"] == []


def test_real_transport_without_network(monkeypatch, db):
    import google.auth
    import google.auth.transport.requests as transport
    from google.auth.credentials import AnonymousCredentials

    monkeypatch.setattr(
        google.auth, "default", lambda **kw: (AnonymousCredentials(), None)
    )

    def fake(session, url, **kw):
        assert kw["timeout"] == (3, 40)
        assert url.startswith(
            "https://aiplatform.googleapis.com/v1/projects/demo/locations/global/"
        )
        assert (
            kw["json"]["contents"][0]["parts"][1]["inlineData"]["mimeType"]
            == "image/jpeg"
        )
        from httpx import Request, Response

        return Response(
            200,
            request=Request("POST", url),
            json={
                "candidates": [
                    {
                        "finishReason": "STOP",
                        "content": {"parts": [{"text": '{"name":""}'}]},
                    }
                ]
            },
        )

    monkeypatch.setattr(transport.AuthorizedSession, "post", fake)
    assert Gemini("demo", 1).ask(db, RID, "prompt", [PHOTO], {}) == {"name": ""}


def test_exact_limit_and_privacy(db):
    api = client(db, lambda *a: ("unknown", None, None))
    photo = PHOTO.ljust(5_000_000, b"\x00")
    expect(
        api.post(
            POST, files=files(dict(META, ocr_text="PRIVATE_OCR"), photo), headers=U
        ),
        200,
        "RecognitionResult",
    )
    record = json.dumps(db.data["users/alice/recognitions/" + RID])
    assert (
        "PRIVATE_OCR" not in record
        and "location" not in record
        and "image" not in record
    )
    expect(
        api.post(POST, files=files(dict(META, heading_deg=float("nan"))), headers=U),
        400,
    )


def test_rejected_card_never_saved(api):
    rejected = fixture("history_entry")
    rejected["artwork"]["verification_status"] = "pending"
    expect(api.put(H + "/" + RID, headers=U, json=rejected), 400)
    rejected["status"] = "uncertain"
    expect(api.put(H + "/" + RID, headers=U, json=rejected), 204)
    assert api.get(H, headers=U).json()["items"][0]["status"] == "uncertain"


@pytest.mark.parametrize(
    "agent,client_hint",
    [("python-httpx2/1.0", "edge"), ("okhttp/4.0", "mobile"), ("other", "unknown")],
)
def test_request_measurements(agent, client_hint, monkeypatch, capsys):
    from unittest.mock import Mock
    import requests

    monkeypatch.setattr(
        sources, "perf_counter", Mock(side_effect=[1, 1.1, 2, 2.25, 3, 3.01])
    )
    response = Mock()
    response.json.return_value = {"entities": {"Q1": {}}, "query": {"pages": []}}
    monkeypatch.setattr(
        sources.requests,
        "get",
        Mock(side_effect=[response, requests.Timeout(), response]),
    )

    def engine(*args):
        sources.entity("Q1")
        with pytest.raises(requests.Timeout):
            sources.entity("Q2")
        sources.query("it.wikipedia", titles="private")
        return "unknown", None, None

    api = client(Memory(), engine)
    headers = {**U, "User-Agent": agent}
    res = api.post(POST, files=files(), headers=headers)
    assert res.status_code == 200
    poll = api.get(GET, headers=headers)
    cached = api.post(POST, files=files(), headers=headers)
    log = capsys.readouterr().out
    assert "private" not in log and "Bearer" not in log
    rows = [json.loads(line) for line in log.splitlines()]
    post, get, hit = [e for e in rows if e["event"] == "api_request"]
    assert post["request_id"] == RID and post["client_hint"] == client_hint
    assert post["wikidata_calls_ms"] == [100, 250] and post["wikidata_ms"] == 350
    assert post["wikipedia_ms"] == 10
    assert hit["wikidata_ms"] == 0 and cached.status_code == 200
    assert get["request_bytes"] == 0 and get["response_bytes"] == len(poll.content)
    assert post["request_bytes"] == len(res.request.content)
    assert post["payload_bytes"] == len(res.request.content) + len(res.content)
    if client_hint == "edge":
        assert post["edge_cloud_bytes"] == post["payload_bytes"]
    elif client_hint == "mobile":
        assert post["direct_cloud_bytes"] == post["payload_bytes"]
    else:
        assert "edge_cloud_bytes" not in post and "direct_cloud_bytes" not in post
