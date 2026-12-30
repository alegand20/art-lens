"""Cloud boundaries only. No live providers or client implementations."""

import copy
import hashlib
from io import BytesIO

import google.auth
import pytest
import requests
from google.auth.credentials import AnonymousCredentials
from google.auth.transport.requests import AuthorizedSession
from PIL import Image
from test_api import GET, META, PHOTO, POST, RID, U, client, expect, files
from test_nodes import ROMA, artwork

from lens import populate, sources
from lens.core import SPEC, Memory, Problem, catalog, publish, register, seed
from lens.demo import fixture
from lens.gemini import Gemini, candidates
from lens.metrics import summarize


def test_supported_contract():
    assert SPEC["info"]["version"] == "1.3.1"


@pytest.mark.parametrize(
    "size,orientation,expected",
    [
        ((1920, 1080), 1, (1920, 1080)),
        ((2400, 1200), 6, (960, 1920)),
        ((600, 800), 1, (600, 800)),
    ],
)
def test_jpeg_for_recognition(size, orientation, expected):
    output = BytesIO()
    exif = Image.Exif()
    exif[274] = orientation
    exif[270] = "private"
    Image.new("RGB", size).save(output, "JPEG", exif=exif)
    seen = []

    def engine(meta, photo, store):
        with Image.open(BytesIO(photo)) as img:
            seen.append((img.size, dict(img.getexif())))
        return "unknown", None, None

    expect(
        client(Memory(), engine).post(
            POST, headers=U, files=files(META, output.getvalue())
        )
    )
    assert seen == [(expected, {})]


def test_location_and_compass(monkeypatch):
    seen = []
    monkeypatch.setattr(sources, "nearby", lambda point: seen.append(point) or [])
    point = {"lat": 0, "lon": 0}
    items = {
        key: dict(artwork(), artwork_id=key, location={"lat": lat, "lon": 0})
        for key, lat in [("wd:Q1", -0.001), ("wd:Q2", 0.0011)]
    }
    meta = dict(META, location=point, heading_deg=0, candidate_ids=[])
    assert candidates(meta, {"items": items})[0]["id"] == "wd:Q2"
    assert (
        candidates(dict(meta, mode="image_only"), {"items": items})[0]["id"] == "wd:Q1"
    )
    assert seen == [point, None]


@pytest.mark.parametrize(
    "fault", ["same_id", "same_sha", "path", "missing", "too_many", "duplicate_work"]
)
def test_failed_update_keeps_entire_previous_version(fault):
    db = Memory()
    rows = fixture("nodes")["nodes"]
    first, second = fixture("sync_changed")["artworks"]
    before = publish(db, [first], rows)
    first["name"] = "changed"
    ref = second["references"][0]
    if fault == "same_id":
        ref.update({k: first["references"][0][k] for k in ("image_id", "asset_path")})
    elif fault == "same_sha":
        ref["sha256"] = first["references"][0]["sha256"]
    elif fault == "path":
        ref["asset_path"] = "/v1/assets/another"
    elif fault == "missing":
        del ref["license"]
    elif fault == "too_many":
        second["references"] = [
            dict(
                ref,
                image_id=str(i),
                sha256=str(i) * 64,
                asset_path="/v1/assets/" + str(i),
            )
            for i in range(5)
        ]
    else:
        second = copy.deepcopy(first)
    with pytest.raises(Problem):
        publish(db, [first, second], admin=True)
    assert catalog(db) == before


def test_seed_checks_every_file_before_upload(tmp_path):
    import json

    a = artwork()
    for i, raw in enumerate([PHOTO, b"not a jpeg"]):
        digest = hashlib.sha256(raw).hexdigest()
        (tmp_path / (digest + ".jpg")).write_bytes(raw)
        ref = dict(
            a["references"][0],
            image_id=digest,
            sha256=digest,
            asset_path="/v1/assets/" + digest,
        )
        (tmp_path / f"Q{i + 1}.json").write_text(
            json.dumps(dict(a, artwork_id=f"wd:Q{i + 1}", references=[ref]))
        )
    db = Memory()
    with pytest.raises(OSError):
        seed(db, tmp_path)
    assert not db.assets and not db.data


def test_provider_timeout_does_not_repeat_inference(monkeypatch):
    db = Memory()
    monkeypatch.setattr(
        google.auth, "default", lambda **kw: (AnonymousCredentials(), None)
    )

    def lost(*args, **kwargs):
        raise requests.ReadTimeout()

    monkeypatch.setattr(AuthorizedSession, "post", lost)
    api = client(db, Gemini("demo", 10))
    for _ in range(2):
        expect(
            api.post(POST, headers=U, files=files(dict(META, mode="image_only"))), 503
        )
        expect(api.get(GET, headers=U), 503)
    assert db.get("system/gemini")["used"] == 1
    key = "users/alice/recognitions/" + RID
    db.put(key, dict(db.get(key), until=0))
    expect(
        client(db, lambda *a: ("unknown", None, None)).post(
            POST, headers=U, files=files()
        )
    )


def test_sparse_work_enriched_once_on_overlapping_full_nodes(monkeypatch):
    db = Memory()
    for key in ["a", "b"]:
        register(db, key, ROMA)
    old = artwork()
    publish(db, [old])
    views = []
    for i in [1, 1, 2, 3]:
        ref = dict(
            old["references"][0],
            image_id=str(i),
            sha256=str(i) * 64,
            asset_path="/v1/assets/" + str(i),
            source_url=f"https://example.org/{i}",
        )
        views.append((ref, {}, PHOTO))
    monkeypatch.setattr(sources, "entity", lambda qid: {"id": qid})
    monkeypatch.setattr(populate, "pictures", lambda data: ["a", "b", "c"])
    monkeypatch.setattr(sources, "references", lambda *a, **kw: iter(views))
    assert populate.populate(db, 1)["a"]["enriched"] == [old["artwork_id"]]
    result = catalog(db)
    assert result["versions"] == {"a": 2, "b": 2}
    assert len(result["items"][old["artwork_id"]]["references"]) == 3
    assert populate.populate(db, 1) == {}
    assert publish(db, [old], enrich=True) == result


def test_same_samples_for_three_configurations():
    rows = []
    for name, tier in [
        ("cloud-only", "cloud"),
        ("gps-compass-sift-cloud", "edge"),
        ("dinov2-megaloc-cloud", "mobile"),
    ]:
        row = {
            "configuration": name,
            "sample": "A",
            "truth": "wd:Q1",
            "prediction": "wd:Q1",
            "status": "recognized",
            "tier": tier,
            "total_ms": 10,
            "mobile_edge_bytes": 0,
            "edge_cloud_bytes": 0,
            "direct_cloud_bytes": 0,
            "sync_bytes": 0,
            "gemini_calls": 0,
        }
        rows.extend(
            [
                row,
                dict(
                    row,
                    sample="B",
                    truth="",
                    prediction="",
                    status="unknown",
                    total_ms=20,
                ),
            ]
        )
    with pytest.raises(ValueError):
        summarize(rows[:2], compare=True)
    result = summarize(rows, compare=True)
    assert len(result) == 3
    assert all(
        r["accuracy"] == 1 and r["mean_ms"] == 15 and r["p95_ms"] == 20
        for r in result.values()
    )
    with pytest.raises(ValueError):
        summarize(rows[:-1])
    with pytest.raises(ValueError):
        summarize([rows[0], dict(rows[0], truth="wrong")])


@pytest.mark.parametrize(
    ("failure", "fallback"),
    [
        ("offline", "rome"),
        ("busy", "rome"),
        ("bad_gateway", "rome"),
        ("outside_bad_gateway", "direct"),
        ("unavailable", "rome"),
        ("all_down", "direct"),
        ("cloud_unavailable", "direct"),
        ("cloud_timeout", "poll"),
    ],
)
def test_simulated_edge_failover(failure, fallback):
    """Drive the cloud API using the team's retry rules and synthetic edge faults."""
    import httpx

    from lens.core import covers

    db = Memory()
    for key, area in [
        ("rome", ROMA),
        (
            "gpu",
            dict(
                ROMA,
                center={"lat": 41.91, "lon": 12.5},
                compute_level=2,
                base_url="https://gpu.example.org",
            ),
        ),
        ("singapore", fixture("node_registration")),
    ]:
        register(db, key, area)
    calls = []

    def engine(meta, photo, store):
        calls.append(meta["request_id"])
        return "unknown", None, "simulated"

    api = client(db, engine)
    outside = failure == "outside_bad_gateway"
    point = {"lat": 41.467, "lon": 12.904} if outside else ROMA["center"]
    nodes = expect(api.get("/v1/nodes", params=point, headers=U), 200, "NodeList")[
        "nodes"
    ]
    route = [n for n in nodes if covers(n, point)]
    if outside:
        assert not route
        route = nodes[:1]
        assert [n["node_id"] for n in route] == ["rome"]
    else:
        assert [n["node_id"] for n in route] == ["gpu", "rome"]
    path = []

    def forward(request):
        path.append(request.url.host)
        assert RID.encode() in request.content and PHOTO in request.content
        if failure == "all_down" or (len(path) == 1 and failure == "offline"):
            raise httpx.ConnectError("offline")
        if len(path) == 1:
            if failure in ("bad_gateway", "outside_bad_gateway"):
                return httpx.Response(502, text="Bad Gateway")
            if failure == "busy":
                return httpx.Response(429, json={"error": {"code": "busy"}})
            if failure == "unavailable":
                return httpx.Response(503, json={"error": {"code": "unavailable"}})
            if failure == "cloud_unavailable":
                return httpx.Response(503, json=fixture("error_cloud_unavailable"))
        received = api.post(POST, files=files(), headers=U)
        if failure == "cloud_timeout":
            return httpx.Response(503, json=fixture("error_cloud_timeout"))
        return httpx.Response(received.status_code, json=received.json())

    with httpx.Client(transport=httpx.MockTransport(forward)) as edges:
        result = None
        for node in route:
            try:
                reply = edges.post(node["base_url"] + POST, files=files())
            except httpx.ConnectError:
                continue
            if reply.status_code == 200:
                result = reply.json()
                break
            if reply.status_code == 502:
                continue
            code = reply.json()["error"]["code"]
            if code == "cloud_timeout":
                path.append("poll")
                result = expect(api.get(GET, headers=U), 200, "RecognitionResult")
                break
            if code == "cloud_unavailable":
                break
            assert code in ("busy", "unavailable")
        if result is None:
            path.append("direct")
            result = expect(
                api.post(POST, headers=U, files=files()), 200, "RecognitionResult"
            )
    expected = ["rome.example.org" if outside else "gpu.example.org"]
    if fallback == "rome" or failure == "all_down":
        expected.append("rome.example.org")
    if fallback != "rome":
        expected.append(fallback)
    assert path == expected
    assert result["request_id"] == RID and calls == [RID]
