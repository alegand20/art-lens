import copy
import hashlib
from concurrent.futures import ThreadPoolExecutor

import pytest
from fastapi.testclient import TestClient
from test_api import PHOTO, U, expect, token

from lens import populate
from lens.api import create
from lens.core import Memory, catalog, publish, register
from lens.demo import LocalCatalog, fixture

PATH = "/v1/nodes"
ROMA = dict(
    center={"lat": 41.9, "lon": 12.5},
    radius_m=10000,
    base_url="https://rome.example.org",
    compute_level=1,
)
SG = fixture("node_registration")
IDS = ["rome", "rome-2", "new-york", "singapore", "z", "a", "b"]


def headers(k):
    return token("demo-" + k)


def app(db):
    return TestClient(
        create(
            db,
            {"alice": "alice"}.get,
            {k: hashlib.sha256(("demo-" + k).encode()).hexdigest() for k in IDS},
            None,
        )
    )


def put(c, k, data, code=204):
    r = c.put(PATH + "/" + k, json=data, headers=headers(k))
    expect(r, code)
    if code == 204:
        assert not r.content


def sync(c, k, v=None, code=200):
    return expect(
        c.post(
            PATH + "/" + k + "/sync", json={"applied_version": v}, headers=headers(k)
        ),
        code,
        "SyncResponse" if code == 200 else "Error",
    )


def listing(c, params=None):
    return expect(c.get(PATH, params=params, headers=U), 200, "NodeList")["nodes"]


def artwork():
    a = fixture("sync_changed")["artworks"][0]
    a["references"][0]["sha256"] = hashlib.sha256(PHOTO).hexdigest()
    return a


def test_empty_and_registration():
    db = Memory()
    c = app(db)
    assert listing(c) == []
    sync(c, "singapore", code=404)
    for auth, code in [(U, 401), (headers("rome"), 403), ({}, 401)]:
        expect(c.put(PATH + "/singapore", json=SG, headers=auth), code)
    put(c, "singapore", dict(SG, enabled=False, last_seen="invalid"))
    assert listing(c)[0]["last_seen"] is None
    assert listing(c)[0]["enabled"]
    assert sync(c, "singapore") == fixture("sync_empty")
    assert sync(c, "singapore", 0)["unchanged"]
    last = listing(c)[0]["last_seen"]
    put(c, "singapore", dict(SG, base_url="https://other.example.org", compute_level=7))
    public = listing(c)
    assert len(public) == 1 and public[0]["last_seen"] == last
    assert (
        public[0]["base_url"] == "https://other.example.org"
        and "compute_level" not in public[0]
    )
    assert sync(c, "singapore") == fixture("sync_empty")


@pytest.mark.parametrize(
    "changes",
    [
        dict(compute_level=0),
        dict(compute_level=True),
        dict(compute_level=1.5),
        dict(radius_m=-1),
        dict(center={"lat": 91, "lon": 0}),
        dict(base_url="broken"),
    ],
)
def test_bad_registration(changes):
    c = app(Memory())
    put(c, "rome", dict(ROMA, **changes), 400)
    assert listing(c) == []


@pytest.mark.parametrize(
    "params",
    [
        {"lat": 42},
        {"lon": 2},
        {"lat": 90.1, "lon": 0},
        {"lat": 20, "lon": -181},
        {"lat": "NaN", "lon": 1},
    ],
)
def test_bad_coordinate_pairs(params):
    expect(app(Memory()).get(PATH, headers=U, params=params), 400)


def test_fixture_and_privacy():
    db = Memory()
    c = app(db)
    desired = fixture("nodes_sorted")["nodes"]
    for row in reversed(desired):
        k = row["node_id"]
        put(c, k, dict(row, compute_level=2 if k == "rome" else 1))
        db.put("beats/" + k, {"last_seen": row["last_seen"]})
    before = copy.deepcopy(db.data)
    assert listing(c, {"lat": 41.894, "lon": 12.489}) == desired
    assert db.data == before


def test_order_coverage_power_distance_disabled():
    db = Memory()
    c = app(db)
    for key, level, lat, radius in [
        ("a", 1, 41.9, 10000),
        ("b", 3, 41.95, 10000),
        ("rome", 3, 41.91, 10000),
        ("z", 5, 41.99, 10),
        ("rome-2", 1, 41.93, 100),
    ]:
        put(
            c,
            key,
            dict(
                ROMA,
                center={"lat": lat, "lon": 12.5},
                compute_level=level,
                radius_m=radius,
            ),
        )

    def ids(pos):
        return [r["node_id"] for r in listing(c, pos)]

    assert ids(ROMA["center"]) == ["rome", "b", "a", "rome-2", "z"]
    assert ids({"lat": 40, "lon": 12.5}) == ["a", "rome", "rome-2", "b", "z"]
    rows = catalog(db)["nodes"]
    rows[0]["enabled"] = False
    publish(db, nodes=rows)
    put(c, "a", dict(ROMA, enabled=True))
    assert "a" not in ids(ROMA["center"]) and "a" in ids(None)
    sync(c, "a", code=403)


def test_replicas_asset_and_independent_versions():
    db = Memory()
    c = app(db)
    art = artwork()
    ref = art["references"][0]
    db.upload(ref["image_id"], PHOTO)
    publish(db, [art])
    put(c, "rome", ROMA)
    first = sync(c, "rome")
    assert first["catalog_version"] == 1
    put(c, "rome-2", dict(ROMA, compute_level=2))
    put(c, "singapore", SG)
    assert sync(c, "rome", 1)["unchanged"]
    assert sync(c, "rome-2")["artworks"] == first["artworks"]
    assert sync(c, "rome-2")["artworks"][0]["node_id"] == "rome"
    for k in ["rome", "rome-2"]:
        assert c.get(ref["asset_path"], headers=headers(k)).content == PHOTO
    expect(c.get(ref["asset_path"], headers=headers("singapore")), 403)
    put(c, "rome-2", dict(ROMA, center=art["location"]))
    assert all(
        sync(c, k, 1)["artworks"][0]["node_id"] == "rome-2" for k in ["rome", "rome-2"]
    )
    publish(db, [dict(art, description="Nuova descrizione")], admin=True)
    for k in ["rome", "rome-2"]:
        assert sync(c, k, 2)["catalog_version"] == 3
    put(c, "rome-2", SG)
    assert sync(c, "rome-2", 3)["artworks"] == []
    assert sync(c, "rome", 3)["artworks"][0]["node_id"] == "rome"
    expect(c.get(ref["asset_path"], headers=headers("rome-2")), 403)
    assert sync(c, "singapore", 0)["unchanged"]
    assert len(catalog(db)["items"]) == 1
    put(c, "rome-2", ROMA)
    publish(db, [dict(art, verification_status="hidden")], admin=True)
    for k in ["rome", "rome-2"]:
        assert not sync(c, k)["artworks"]


def test_concurrent_registrations():
    db = Memory()
    with ThreadPoolExecutor(5) as pool:
        list(pool.map(lambda k: register(db, k, ROMA), IDS * 2))
    assert sorted(n["node_id"] for n in catalog(db)["nodes"]) == sorted(IDS)


def test_separate_population(tmp_path, monkeypatch):
    file = tmp_path / "test.db"
    db = LocalCatalog(file)
    c = app(db)

    def ranked(*args):
        return [(50, "Q10285", "monument")]

    monkeypatch.setattr(populate, "ranked", ranked)
    monkeypatch.setattr(populate, "top_up", lambda *args: False)
    art = artwork()
    monkeypatch.setattr(
        populate,
        "make_card",
        lambda *a: (art, {art["references"][0]["image_id"]: PHOTO}),
    )
    for k in ["rome", "rome-2"]:
        put(c, k, ROMA)
    assert sync(c, "rome")["catalog_version"] == 0
    assert populate.populate(LocalCatalog(file), 1)["rome"]["added"] == ["Q10285"]
    assert populate.populate(LocalCatalog(file), 1) == {}
    for k in ["rome", "rome-2"]:
        r = sync(c, k, 0)
        assert len(r["artworks"]) == 1
        assert (
            c.get(
                r["artworks"][0]["references"][0]["asset_path"], headers=headers(k)
            ).content
            == PHOTO
        )
    assert len(catalog(db)["items"]) == 1


def test_population_scoring_and_duplicate():
    assert (
        populate.languages(
            {"enwiki": {}, "itwiki": {}, "enwikiquote": {}, "commonswiki": {}}
        )
        == 2
    )
    assert populate.classify("statua antica di Roma") == "statue"
    assert populate.classify("fermata del tram") is None
    assert populate.duplicate(
        dict(artwork(), artwork_id="wd:Q3", sources=[]), [artwork()]
    )


def test_no_shared_image_under_a_second_identity():
    db = Memory()
    first = artwork()
    second = dict(
        first,
        name="different",
        artwork_id="wd:Q3",
        sources=[{"url": "https://example.org/details", "title": "Test"}],
    )
    publish(db, [first])
    publish(db, [second])
    assert len(catalog(db)["items"]) == 1


def test_location_precision():
    def entity(precision):
        value = {
            "globe": "http://www.wikidata.org/entity/Q2",
            "precision": precision,
            "latitude": 41.9,
            "longitude": 12.5,
        }
        return {
            "claims": {
                "P625": [
                    {"rank": "normal", "mainsnak": {"datavalue": {"value": value}}}
                ]
            }
        }

    from lens.sources import precise_location

    assert precise_location(entity(0.0001))
    assert not precise_location(entity(0.012))
    assert not precise_location(entity(None))
