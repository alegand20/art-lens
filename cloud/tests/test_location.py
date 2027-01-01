"""Local replay of the metadata shapes seen in Rome. No real photos, API or credentials."""

import hashlib
from unittest.mock import Mock
from uuid import uuid4

import pytest
import requests
from test_api import GET, PHOTO, POST, RID, H, N, U, client, expect, files, token
from test_nodes import ROMA

from lens import location, sources
from lens.core import Memory, catalog, register
from lens.demo import fixture
from lens.gemini import Gemini, candidates


def claim(value, rank="normal", **qualifiers):
    return {
        "rank": rank,
        "mainsnak": {"datavalue": {"value": value}},
        "qualifiers": qualifiers,
    }


def date(year):
    return [
        {"datavalue": {"value": {"time": f"+{year}-00-00T00:00:00Z", "precision": 9}}}
    ]


def point(lat=41.89944444, lon=12.47472222, precision=1 / 3600):
    return claim(
        {
            "globe": "http://www.wikidata.org/entity/Q2",
            "latitude": lat,
            "longitude": lon,
            "precision": precision,
        }
    )


def entity(qid, name, **claims):
    return {
        "id": qid,
        "labels": {"it": {"value": name}},
        "descriptions": {"en": {"value": "Test artwork"}},
        "sitelinks": {"itwiki": {"title": name}},
        "claims": {"P31": [claim({"id": "Q3305213"})], **claims},
    }


def venue(qid="Q3657340", name="Cappella Contarelli"):
    return entity(qid, name, P31=[claim({"id": "Q108325"})], P625=[point()])


def painting(**claims):
    return entity("Q969377", "Vocazione di san Matteo", **claims)


@pytest.fixture
def flow(monkeypatch):
    def offline(*args, **kwargs):
        pytest.fail("Tests must not contact external services")

    monkeypatch.setattr(requests.Session, "request", offline)
    db = Memory()
    for name in ("rome", "other"):
        register(db, name, dict(ROMA, base_url=f"https://{name}.example.org"))
    mock = Gemini("demo", 2)
    answers = Mock(
        side_effect=lambda *a: (
            {"name": work["labels"]["it"]["value"], "kind": kind, "clear": True}
            if len(a[3]) == 1
            else {"same": True, "distinctive_features": "matching subject"}
        )
    )
    monkeypatch.setattr(mock, "ask", answers)
    api = client(db, mock)
    entities = {}
    lookups = []

    def fetch(key, **kwargs):
        lookups.append(key)
        if key != work["id"]:
            assert answers.call_count == 2
        if key not in entities:
            raise requests.Timeout()
        return entities[key]

    monkeypatch.setattr(sources, "entity", fetch)
    monkeypatch.setattr(sources, "identity", lambda _: work["id"])

    def views(data):
        ref = fixture("sync_changed")["artworks"][0]["references"][0]
        raw = b"reference-" + data["id"].encode()
        digest = hashlib.sha256(raw).hexdigest()
        ref.update(image_id=digest, sha256=digest, asset_path="/v1/assets/" + digest)
        yield ref, fixture("sync_changed")["artworks"][0]["image"], raw

    monkeypatch.setattr(sources, "references", views)
    work = painting()
    kind = "painting"

    def run(obj, *places, category="painting", rid=RID, frozen=False):
        nonlocal work, kind
        mock.freeze_catalog = frozen
        work, kind = obj, category
        entities.update({o["id"]: o for o in (obj, *places)})
        meta = dict(fixture("recognize_metadata_image_only"), request_id=rid)
        answers.reset_mock()
        result = expect(
            api.post(POST, files=files(meta), headers=U), 200, "RecognitionResult"
        )
        assert answers.call_count == 2
        assert answers.call_args.args[3][1] != PHOTO
        assert (
            expect(api.get(GET.replace(RID, rid), headers=U), 200, "RecognitionResult")
            == result
        )
        return result

    return db, api, run, lookups, answers


def pull(api, key="rome", version=None):
    return expect(
        api.post(
            f"/v1/nodes/{key}/sync",
            json={"applied_version": version},
            headers=N if key == "rome" else token("second"),
        ),
        200,
        "SyncResponse",
    )


def test_lateran_missing_precision(flow):
    db, api, run, lookups, _ = flow
    result = run(
        entity(
            "Q84090",
            "Basilica di San Giovanni in Laterano",
            P625=[point(41.885905555556, 12.506155555556, None)],
        ),
        category="building",
    )
    assert result["status"] == "recognized"
    a = result["artwork"]
    assert a["location"] == {"lat": 41.885905555556, "lon": 12.506155555556}
    assert "Approximate" in a["sources"][-1]["title"]
    assert lookups == ["Q84090"]
    assert len(pull(api)["artworks"]) == 1


def test_caravaggio_venue_replicated_to_both_nodes(flow):
    db, api, run, lookups, _ = flow
    result = run(painting(P276=[claim({"id": "Q3657340"})]), venue())
    assert result["status"] == "recognized"
    a = result["artwork"]
    assert a["location"] == {"lat": 41.89944444, "lon": 12.47472222}
    assert a["references"] == []
    assert lookups == ["Q969377", "Q3657340"]
    assert a["sources"][-1]["title"] == "Approximate location · Cappella Contarelli"
    assert a["sources"][-1]["url"].endswith("Q3657340#P625")
    first = pull(api)
    assert first["artworks"] == pull(api, "other")["artworks"]
    assert first["artworks"][0]["location"] == a["location"]
    assert pull(api, version=first["catalog_version"])["unchanged"]
    assert PHOTO not in db.assets.values()


@pytest.mark.parametrize(
    "reason",
    [
        "timeout",
        "absent",
        "ownership",
        "ambiguous",
        "cycle",
        "city",
        "past",
        "future",
        "invalid",
        "too_deep",
    ],
)
def test_location_failure_keeps_result_and_history(flow, reason):
    db, api, run, lookups, _ = flow
    place = venue()
    links = [claim({"id": place["id"]})]
    work = painting(P276=links)
    targets = [place]
    if reason == "timeout":
        targets = []
    if reason == "absent":
        work = painting()
    if reason == "ownership":
        work = painting(P195=links)
    if reason == "ambiguous":
        links.append(claim({"id": "Q987"}))
    if reason == "cycle":
        links[0] = claim({"id": work["id"]})
    if reason == "city":
        targets = [
            entity(place["id"], "Roma", P31=[claim({"id": "Q515"})], P625=[point()])
        ]
    if reason in ("past", "future"):
        links[0]["qualifiers"] = (
            {"P582": date(1999)} if reason == "past" else {"P580": date(2999)}
        )
    if reason == "invalid":
        work = painting(P625=[claim({"globe": "earth", "latitude": "x"})])
    if reason == "too_deep":
        targets = [
            entity(place["id"], "Sala 1", P361=[claim({"id": "Q2"})]),
            entity("Q2", "Sala 2", P276=[claim({"id": "Q3"})]),
            venue("Q3"),
        ]
    result = run(work, *targets)
    assert len(lookups) <= 3 and "Q3" not in lookups
    assert result["status"] == "recognized"
    a = result["artwork"]
    assert a["node_id"] is None and a["location"] is None
    assert catalog(db)["items"][a["artwork_id"]]["references"]
    for key in ("rome", "other"):
        assert pull(api, key, 0)["unchanged"]
    body = dict(
        fixture("history_entry"),
        artwork=a,
        status="recognized",
        mode="image_only",
        resolved_by="cloud",
    )
    expect(api.put(H + "/" + RID, headers=U, json=body), 204)
    page = expect(api.get(H, headers=U), 200, "HistoryPage")
    assert page["items"][0]["artwork"]["location"] is None


def test_location_retry_and_shared_museum(flow):
    db, api, run, lookups, _ = flow
    work = painting(P276=[claim({"id": "Q11"})])
    assert run(work)["artwork"]["location"] is None
    room = entity("Q11", "Sala 1", P361=[claim({"id": "Q12"})])
    museum = venue("Q12", "Museo di prova")
    found = run(work, room, museum, rid=str(uuid4()))["artwork"]
    assert found["location"] and found["revision"] == 2
    assert lookups == ["Q969377", "Q11", "Q969377", "Q11", "Q12"]
    previous = pull(api)
    assert len(previous["artworks"]) == 1
    other = entity("Q16", "Seconda opera", P276=[claim({"id": "Q12"})])
    assert (
        run(other, museum, category="statue", rid=str(uuid4()))["status"]
        == "recognized"
    )
    assert len(pull(api, version=previous["catalog_version"])["artworks"]) == 2


def test_uncertain_visual_evidence_does_not_trigger_geolocation(flow):
    db, api, run, lookups, answers = flow
    answers.side_effect = [
        dict(name="Vocazione di san Matteo", kind="painting", clear=True),
        dict(same=False, distinctive_features=""),
    ]
    result = run(painting(P276=[claim({"id": "Q3657340"})]), venue())
    assert result["status"] == "uncertain" and result["reason"] == "visual_mismatch"
    assert lookups == ["Q969377"] and not catalog(db)["items"]


def test_rank_dates_and_earth():
    good = point()
    old = point(45, 10)
    old["qualifiers"] = {"P582": date(2000)}
    assert location.direct(painting(P625=[old, good]))[0]["lat"] == 41.89944444
    assert location.direct(painting(P625=[point(46, 8), good]))[0] is None
    assert (
        location.direct(painting(P625=[point(46, 8), dict(good, rank="preferred")]))[0][
            "lat"
        ]
        == 41.89944444
    )
    assert location.direct(painting(P625=[dict(good, rank="deprecated")]))[0] is None
    for bad in [
        point(41.9, 12.5, None),
        point(0, 0),
        point(91),
        point(lon=181),
        point(precision=0.1),
        point(float("nan")),
        claim(
            {
                "globe": "http://www.wikidata.org/entity/Q111",
                "latitude": 1,
                "longitude": 1,
                "precision": 0.001,
            }
        ),
    ]:
        assert location.direct(painting(P625=[bad]))[0] is None


def test_unknown_location_never_counts_as_zero_distance(monkeypatch):
    monkeypatch.setattr(sources, "nearby", lambda _: [])
    items = {
        "wd:Q1": dict(artwork_id="wd:Q1", name="unknown", location=None),
        "wd:Q2": dict(artwork_id="wd:Q2", name="near", location=ROMA["center"]),
    }
    result = candidates(
        dict(mode="on_site", location=ROMA["center"], heading_deg=90), {"items": items}
    )
    assert result[0]["name"] == "near"


def test_expired_location_is_ignored_and_ownership_is_not_a_venue(flow):
    db, api, run, lookups, _ = flow
    work = painting(
        P276=[claim({"id": "Q10"}, P582=date(2010)), claim({"id": "Q11"})],
        P195=[claim({"id": "Q12"})],
    )
    result = run(work, venue("Q11", "Museo di prova"))
    assert lookups == ["Q969377", "Q11"]
    assert result["artwork"]["sources"][-1]["url"].endswith("/Q11#P625")


def test_direct_position_has_priority(flow):
    db, api, run, lookups, _ = flow
    result = run(painting(P625=[point(41.894, 12.493)], P276=[claim({"id": "Q11"})]))
    assert lookups == ["Q969377"]
    assert result["artwork"]["location"] == dict(lat=41.894, lon=12.493)


def test_conflicting_points_cannot_be_overridden_by_a_venue(flow):
    db, api, run, lookups, _ = flow
    work = painting(P625=[point(), point(46, 8)], P276=[claim({"id": "Q3657340"})])
    result = run(work, venue())
    assert result["artwork"]["location"] is None
    assert lookups == ["Q969377"]


def test_measurement_discovery_keeps_catalog_and_assets_frozen(flow):
    db, api, run, _, _ = flow
    before = catalog(db)
    work = painting(P276=[claim({"id": "Q3657340"})])
    result = run(work, venue(), frozen=True)
    assert result["status"] == "recognized" and result["artwork"]["location"]
    assert result["artwork"]["references"] == []
    assert catalog(db) == before and not db.assets
    for node in ("rome", "other"):
        assert pull(api, node, before["versions"][node])["unchanged"]
    # Turning the flag off restores publication without resetting the store.
    run(work, venue(), rid=str(uuid4()))
    assert len(pull(api)["artworks"]) == 1 and db.assets


def test_measurement_location_fix_is_response_only(flow):
    db, api, run, _, _ = flow
    work = painting(P276=[claim({"id": "Q3657340"})])
    assert run(work)["artwork"]["location"] is None
    before = catalog(db)
    result = run(work, venue(), rid=str(uuid4()), frozen=True)
    assert result["artwork"]["location"] and catalog(db) == before
    assert pull(api)["artworks"] == []
